package com.easybi.ai.describe;

import com.easybi.access.AccessPlanner;
import com.easybi.access.AccessPlanner.PlannedColumn;
import com.easybi.access.AccessPlanner.TableAccessPlan;
import com.easybi.access.SecuredQueryBuilder;
import com.easybi.access.SecuredQueryBuilder.SecuredQuery;
import com.easybi.ai.AiGateway;
import com.easybi.ai.AiGateway.Feature;
import com.easybi.ai.AiProperties;
import com.easybi.ai.describe.DescriptionApi.ColumnDescription;
import com.easybi.ai.describe.DescriptionApi.ColumnReview;
import com.easybi.ai.describe.DescriptionApi.DescriptionView;
import com.easybi.ai.describe.DescriptionApi.ReviewRequest;
import com.easybi.ai.describe.DescriptionApi.ReviewStatus;
import com.easybi.ai.provider.AiCompletion;
import com.easybi.ai.provider.AiException;
import com.easybi.ai.provider.AiPrompt;
import com.easybi.audit.AuditService;
import com.easybi.catalog.CatalogQueryService;
import com.easybi.catalog.CatalogViews.ColumnView;
import com.easybi.catalog.CatalogViews.Page;
import com.easybi.catalog.CatalogViews.TableDetail;
import com.easybi.catalog.CatalogViews.TableSummary;
import com.easybi.common.ApiException;
import com.easybi.dataset.DatasetResolver;
import com.easybi.identity.AppUser;
import com.easybi.knowledge.KnowledgeModel.ColumnRole;
import com.easybi.knowledge.KnowledgeModel.TableKind;
import com.easybi.knowledge.KnowledgeModel.ValueMeaning;
import com.easybi.profile.ColumnProfiler.TopValue;
import com.easybi.profile.ProfileService;
import com.easybi.connection.SourceHandle;
import com.easybi.connection.SourceRegistry;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * AI descriptions of tables and their columns (AI-META-01..03): generation, review (approve, edit, reject) and the
 * review queue. Suggestions never replace database comments; they are stored and shown apart, marked as AI.
 */
@Service
public class DescriptionService {

    private static final Logger log = LoggerFactory.getLogger(DescriptionService.class);
    static final int MAX_TABLE_TEXT = 1000;
    static final int MAX_COLUMN_TEXT = 500;
    static final int SAMPLE_ROWS = 20;
    static final int SAMPLES_PER_COLUMN = 3;
    static final int SAMPLE_TEXT = 40;
    static final int MAX_GRAIN = 300;
    static final int MAX_UNIT = 40;
    static final int MAX_MEANING = 200;

    private final AiGateway ai;
    private final CatalogQueryService catalog;
    private final DescriptionRepository repository;
    private final AccessPlanner planner;
    private final SourceRegistry sources;
    private final AuditService audit;
    private final JsonMapper json;
    private final boolean includeSampleValues;
    private final DescriptionContextBuilder contexts;
    private final ProfileService profiles;

    public DescriptionService(AiGateway ai, CatalogQueryService catalog, DescriptionRepository repository,
                              AccessPlanner planner, SourceRegistry sources, AuditService audit, JsonMapper json,
                              AiProperties properties, DescriptionContextBuilder contexts, ProfileService profiles) {
        this.contexts = contexts;
        this.profiles = profiles;
        this.ai = ai;
        this.catalog = catalog;
        this.repository = repository;
        this.planner = planner;
        this.sources = sources;
        this.audit = audit;
        this.json = json;
        this.includeSampleValues = properties.descriptions().includeSampleValues();
    }

    public DescriptionView view(long tableId) {
        return repository.view(tableId).orElseThrow(DescriptionService::notFound);
    }

    /** Interactive generation for one table: rate-limited per user; profiles the table first when it has no profile. */
    public DescriptionView generate(AppUser user, long tableId) {
        ai.admit(user, Feature.TABLE_DESCRIPTION);
        try {
            profiles.profileMissing(user.username(), List.of(tableId));
        } catch (RuntimeException e) {
            log.warn("Profiling table {} before describing it failed: {}", tableId, e.getMessage());
        }
        describe(user, user.username(), tableId);
        return view(tableId);
    }

    /**
     * Generates and stores a suggestion for one table (used by background jobs too, without the rate limit).
     *
     * @param sampleUser whose row and column policies limit sample values (null: no samples)
     * @return tokens the model used (the provider's count, else an estimate from the text length)
     */
    long describe(AppUser sampleUser, String actor, long tableId) {
        TableDetail detail = catalog.table(tableId).orElseThrow(DescriptionService::notFound);
        if (!"ACTIVE".equals(detail.status())) {
            throw new ApiException(HttpStatus.CONFLICT, "This table no longer exists in the source");
        }
        Map<String, List<String>> samples = includeSampleValues && sampleUser != null
                ? sampleValues(sampleUser, tableId) : Map.of();
        DescriptionContext context = contexts.build(tableId, detail.canonicalId(), samples, includeSampleValues);
        AiPrompt prompt = DescriptionPrompts.build(detail, context, json);
        AiCompletion completion = ai.complete(actor, Feature.TABLE_DESCRIPTION, prompt,
                Map.of("tableId", tableId, "sampleValues", !context.samples().isEmpty(),
                        "promptVersion", DescriptionPrompts.VERSION));
        Suggestion suggestion = parse(completion.json(), detail.columns(), context);
        repository.saveSuggestion(tableId, suggestion, completion.model(), searchWords(suggestion));
        audit.record(actor, "AI_DESCRIPTION_SUGGESTED", "TABLE", tableId, Map.of(
                "table", detail.table().schema() + "." + detail.table().name(),
                "columns", suggestion.columns().size()));
        return tokens(completion, prompt);
    }

    static long tokens(AiCompletion completion, AiPrompt prompt) {
        if (completion.usage() != null && completion.usage().totalTokens() != null) {
            return completion.usage().totalTokens();
        }
        if (completion.usage() != null && completion.usage().inputTokens() != null
                && completion.usage().outputTokens() != null) {
            return (long) completion.usage().inputTokens() + completion.usage().outputTokens();
        }
        long chars = prompt.system().length() + (completion.text() == null ? 0 : completion.text().length());
        for (AiPrompt.AiMessage m : prompt.messages()) {
            chars += m.text().length();
        }
        return chars / 4;
    }

    /** A drafted column: description, role, unit and meanings of code values seen in the data. */
    record ColumnSuggestion(String description, ColumnRole role, String unit, List<ValueMeaning> values) {
    }

    record Suggestion(String table, TableKind kind, String grain, Map<String, ColumnSuggestion> columns) {
    }

    static Suggestion parse(JsonNode answer, List<ColumnView> columns) {
        return parse(answer, columns, DescriptionContext.NONE);
    }

    /**
     * Keeps only text for the table and its real columns, cleaned and capped. Code meanings are kept only for
     * CODE and FLAG columns and only for values seen in the data (top values or samples), or, for numeric and
     * boolean columns, values within the profiled range: the model may not invent codes.
     */
    static Suggestion parse(JsonNode answer, List<ColumnView> columns, DescriptionContext context) {
        if (answer == null || !answer.path("table").isString() || clean(answer.path("table").asString()).isEmpty()) {
            throw AiException.unreadable();
        }
        Map<String, ColumnView> byName = new HashMap<>();
        Map<String, ColumnView> byLowerName = new HashMap<>();
        for (ColumnView c : columns) {
            byName.put(c.name(), c);
            byLowerName.putIfAbsent(c.name().toLowerCase(Locale.ROOT), c);
        }
        Map<String, ColumnSuggestion> texts = new LinkedHashMap<>();
        for (JsonNode item : answer.path("columns")) {
            if (!item.path("name").isString() || !item.path("description").isString()) {
                continue;
            }
            String name = item.path("name").asString();
            ColumnView column = byName.getOrDefault(name, byLowerName.get(name.toLowerCase(Locale.ROOT)));
            String text = cap(clean(item.path("description").asString()), MAX_COLUMN_TEXT);
            if (column == null || text.isEmpty() || texts.containsKey(column.name())) {
                continue;
            }
            ColumnRole role = ColumnRole.parse(item.path("role").asString(null));
            String unit = item.path("unit").isString() ? cap(clean(item.path("unit").asString()), MAX_UNIT) : "";
            List<ValueMeaning> values = role == ColumnRole.CODE || role == ColumnRole.FLAG
                    ? meanings(item.path("values"), column, context) : List.of();
            texts.put(column.name(), new ColumnSuggestion(text, role, unit.isEmpty() ? null : unit, values));
        }
        String grain = answer.path("grain").isString() ? cap(clean(answer.path("grain").asString()), MAX_GRAIN) : "";
        return new Suggestion(cap(clean(answer.path("table").asString()), MAX_TABLE_TEXT),
                TableKind.parse(answer.path("kind").asString(null)), grain.isEmpty() ? null : grain, texts);
    }

    private static List<ValueMeaning> meanings(JsonNode items, ColumnView column, DescriptionContext context) {
        Set<String> seen = new HashSet<>(context.samples().getOrDefault(column.name(), List.of()));
        DescriptionContext.ProfileFacts profile = context.profiles().get(column.name());
        if (profile != null && profile.topValues() != null) {
            profile.topValues().stream().map(TopValue::value).forEach(seen::add);
        }
        List<ValueMeaning> values = new ArrayList<>();
        Set<String> taken = new HashSet<>();
        for (JsonNode item : items) {
            if (values.size() >= DescriptionPrompts.MAX_VALUE_MEANINGS || !item.path("value").isString()
                    || !item.path("meaning").isString()) {
                continue;
            }
            String value = item.path("value").asString();
            String meaning = cap(clean(item.path("meaning").asString()), MAX_MEANING);
            if (!meaning.isEmpty() && taken.add(value) && (seen.contains(value) || inRange(value, column, profile))) {
                values.add(new ValueMeaning(value, meaning));
            }
        }
        return List.copyOf(values);
    }

    /** A number within the profiled min and max of a numeric column, or true/false of a boolean one. */
    static boolean inRange(String value, ColumnView column, DescriptionContext.ProfileFacts profile) {
        String type = column.dataType() == null ? "" : column.dataType().toLowerCase(Locale.ROOT);
        if (type.startsWith("bool")) {
            return value.equalsIgnoreCase("true") || value.equalsIgnoreCase("false");
        }
        if (profile == null || profile.min() == null || profile.max() == null) {
            return false;
        }
        try {
            java.math.BigDecimal v = new java.math.BigDecimal(value.trim());
            return v.compareTo(new java.math.BigDecimal(profile.min().trim())) >= 0
                    && v.compareTo(new java.math.BigDecimal(profile.max().trim())) <= 0;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    @Transactional
    public DescriptionView review(AppUser user, long tableId, ReviewRequest request) {
        DescriptionView current = view(tableId);
        if (request == null || request.status() == null && (request.columns() == null || request.columns().isEmpty())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Say whether to approve or reject the description");
        }
        if (request.status() != null) {
            String text = request.description() != null ? cap(clean(request.description()), MAX_TABLE_TEXT)
                    : current.aiDescription();
            if (request.status() == ReviewStatus.APPROVED && (text == null || text.isEmpty())) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "There is no description to approve; write one or "
                        + "generate a suggestion first");
            }
            boolean approved = request.status() == ReviewStatus.APPROVED;
            TableKind kind = request.kind() != null ? request.kind() : current.kind();
            String grain = request.grain() != null ? blankToNull(cap(clean(request.grain()), MAX_GRAIN))
                    : current.grain();
            repository.reviewTable(tableId, request.status().name(), approved ? text : null,
                    approved ? kind : null, approved ? grain : null, user.username(), approved ? words(text) : null);
        }
        Map<String, ColumnDescription> columns = new HashMap<>();
        current.columns().forEach(c -> columns.put(c.name(), c));
        List<ColumnReview> reviews = request.columns() != null ? request.columns()
                : current.columns().stream().filter(c -> "SUGGESTED".equals(c.aiStatus()))
                        .map(c -> new ColumnReview(c.name(), request.status(), null)).toList();
        int reviewed = 0;
        for (ColumnReview r : reviews) {
            if (r == null || r.name() == null || r.status() == null) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "Every column review needs a name and a status");
            }
            ColumnDescription column = columns.get(r.name());
            if (column == null) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "The table has no column named '"
                        + DatasetResolver.shorten(r.name()) + "'");
            }
            String text = r.description() != null ? cap(clean(r.description()), MAX_COLUMN_TEXT)
                    : column.aiDescription();
            if (r.status() == ReviewStatus.APPROVED && (text == null || text.isEmpty())) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "Column '" + r.name() + "' has no description to "
                        + "approve");
            }
            if (r.status() == ReviewStatus.APPROVED) {
                repository.reviewColumn(tableId, r.name(), r.status().name(), text,
                        r.role() != null ? r.role() : column.role(),
                        r.unit() != null ? blankToNull(cap(clean(r.unit()), MAX_UNIT)) : column.unit(),
                        r.values() != null ? reviewedValues(r.values()) : column.values(), user.username());
            } else {
                repository.reviewColumn(tableId, r.name(), r.status().name(), null, null, null, List.of(),
                        user.username());
            }
            reviewed++;
        }
        audit.record(user.username(), "AI_DESCRIPTION_REVIEWED", "TABLE", tableId, Map.of(
                "table", current.schema() + "." + current.table(),
                "status", request.status() == null ? "UNCHANGED" : request.status().name(),
                "edited", request.description() != null, "columns", reviewed));
        return view(tableId);
    }

    /** A reviewer's code meanings: cleaned, capped, without blanks or repeated values. */
    public static List<ValueMeaning> reviewedValues(List<ValueMeaning> values) {
        List<ValueMeaning> kept = new ArrayList<>();
        Set<String> taken = new HashSet<>();
        for (ValueMeaning v : values) {
            if (v == null || v.value() == null || v.meaning() == null || kept.size() >= 50) {
                continue;
            }
            String value = cap(v.value().replaceAll("\\p{Cntrl}", ""), 100);
            String meaning = cap(clean(v.meaning()), MAX_MEANING);
            if (!value.isEmpty() && !meaning.isEmpty() && taken.add(value)) {
                kept.add(new ValueMeaning(value, meaning));
            }
        }
        return List.copyOf(kept);
    }

    private static String blankToNull(String value) {
        return value == null || value.isEmpty() ? null : value;
    }

    public Page<TableSummary> queue(String status, Long schemaId, int page, int size) {
        String s = status == null || status.isBlank() ? "SUGGESTED" : status.trim().toUpperCase(Locale.ROOT);
        if (!Set.of("NONE", "SUGGESTED", "APPROVED", "REJECTED").contains(s)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "status must be NONE, SUGGESTED, APPROVED or REJECTED");
        }
        return repository.tablesWithStatus(s, schemaId, Math.max(page, 0), Math.clamp(size, 1, 200));
    }

    /**
     * Up to three distinct values per visible, unmasked column from a few rows the user may see. Hidden and masked
     * columns never contribute; a table the user sees no rows of contributes nothing. Failures only lose samples.
     */
    Map<String, List<String>> sampleValues(AppUser user, long tableId) {
        try {
            TableAccessPlan plan = planner.plan(user, tableId);
            List<PlannedColumn> visible = plan.columns().stream().filter(c -> !c.masked()).toList();
            if (plan.noRows() || visible.isEmpty()) {
                return Map.of();
            }
            TableAccessPlan unmasked = new TableAccessPlan(plan.tableId(), plan.schema(), plan.table(), visible,
                    plan.hiddenColumns(), plan.rowFilters(), false, null);
            SourceHandle source = sources.forTable(tableId);
            SecuredQuery query = SecuredQueryBuilder.selectRows(unmasked, SAMPLE_ROWS, source.dialect());
            Map<String, Set<String>> values = new LinkedHashMap<>();
            source.jdbc().sql(query.sql()).params(query.params()).withMaxRows(SAMPLE_ROWS).query(rs -> {
                for (int i = 0; i < visible.size(); i++) {
                    Object value = rs.getObject(i + 1);
                    if (value == null || value instanceof byte[]) {
                        continue;
                    }
                    Set<String> set = values.computeIfAbsent(visible.get(i).name(), k -> new LinkedHashSet<>());
                    if (set.size() < SAMPLES_PER_COLUMN) {
                        set.add(cap(String.valueOf(value), SAMPLE_TEXT));
                    }
                }
            });
            Map<String, List<String>> result = new LinkedHashMap<>();
            values.forEach((k, v) -> result.put(k, List.copyOf(v)));
            audit.record(user.username(), "AI_SAMPLE_VALUES_READ", "TABLE", tableId, Map.of(
                    "columns", result.size(), "rowFilters", plan.rowFilters().size()));
            return result;
        } catch (RuntimeException e) {
            log.warn("Sample values for table {} unavailable: {}", tableId, e.getMessage());
            return Map.of();
        }
    }

    private static String searchWords(Suggestion s) {
        List<String> parts = new ArrayList<>();
        parts.add(s.table());
        s.columns().values().forEach(c -> parts.add(c.description()));
        return words(String.join(" ", parts));
    }

    /** Lower-case words for the catalog search text. */
    static String words(String text) {
        if (text == null) {
            return null;
        }
        Set<String> words = new LinkedHashSet<>();
        for (String w : text.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}]+")) {
            if (!w.isEmpty()) {
                words.add(w);
            }
        }
        return String.join(" ", words);
    }

    /** Removes control characters and collapses whitespace. */
    public static String clean(String text) {
        return text == null ? "" : text.replaceAll("\\p{Cntrl}", " ").replaceAll("\\s+", " ").trim();
    }

    public static String cap(String text, int max) {
        return text.length() <= max ? text : text.substring(0, max - 1) + "…";
    }

    private static ApiException notFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "Table not found");
    }
}
