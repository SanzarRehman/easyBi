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
import com.easybi.connection.SourceHandle;
import com.easybi.connection.SourceRegistry;
import java.util.ArrayList;
import java.util.HashMap;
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

    private final AiGateway ai;
    private final CatalogQueryService catalog;
    private final DescriptionRepository repository;
    private final AccessPlanner planner;
    private final SourceRegistry sources;
    private final AuditService audit;
    private final JsonMapper json;
    private final boolean includeSampleValues;

    public DescriptionService(AiGateway ai, CatalogQueryService catalog, DescriptionRepository repository,
                              AccessPlanner planner, SourceRegistry sources, AuditService audit, JsonMapper json,
                              AiProperties properties) {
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

    /** Interactive generation for one table: rate-limited per user. */
    public DescriptionView generate(AppUser user, long tableId) {
        ai.admit(user, Feature.TABLE_DESCRIPTION);
        describe(user, user.username(), tableId);
        return view(tableId);
    }

    /**
     * Generates and stores a suggestion for one table (used by background jobs too, without the rate limit).
     *
     * @param sampleUser whose row and column policies limit sample values (null: no samples)
     */
    void describe(AppUser sampleUser, String actor, long tableId) {
        TableDetail detail = catalog.table(tableId).orElseThrow(DescriptionService::notFound);
        if (!"ACTIVE".equals(detail.status())) {
            throw new ApiException(HttpStatus.CONFLICT, "This table no longer exists in the source");
        }
        Map<String, List<String>> samples = includeSampleValues && sampleUser != null
                ? sampleValues(sampleUser, tableId) : Map.of();
        AiPrompt prompt = DescriptionPrompts.build(detail, samples, json);
        AiCompletion completion = ai.complete(actor, Feature.TABLE_DESCRIPTION, prompt,
                Map.of("tableId", tableId, "sampleValues", !samples.isEmpty()));
        Suggestion suggestion = parse(completion.json(), detail.columns());
        repository.saveSuggestion(tableId, suggestion.table(), suggestion.columns(), completion.model(),
                searchWords(suggestion));
        audit.record(actor, "AI_DESCRIPTION_SUGGESTED", "TABLE", tableId, Map.of(
                "table", detail.table().schema() + "." + detail.table().name(),
                "columns", suggestion.columns().size()));
    }

    record Suggestion(String table, Map<String, String> columns) {
    }

    /** Keeps only text for the table and its real columns, cleaned and capped. */
    static Suggestion parse(JsonNode answer, List<ColumnView> columns) {
        if (answer == null || !answer.path("table").isString() || clean(answer.path("table").asString()).isEmpty()) {
            throw AiException.unreadable();
        }
        Map<String, String> byName = new HashMap<>();
        Map<String, String> byLowerName = new HashMap<>();
        for (ColumnView c : columns) {
            byName.put(c.name(), c.name());
            byLowerName.putIfAbsent(c.name().toLowerCase(Locale.ROOT), c.name());
        }
        Map<String, String> texts = new LinkedHashMap<>();
        for (JsonNode item : answer.path("columns")) {
            if (!item.path("name").isString() || !item.path("description").isString()) {
                continue;
            }
            String name = item.path("name").asString();
            String column = byName.getOrDefault(name, byLowerName.get(name.toLowerCase(Locale.ROOT)));
            String text = cap(clean(item.path("description").asString()), MAX_COLUMN_TEXT);
            if (column != null && !text.isEmpty()) {
                texts.putIfAbsent(column, text);
            }
        }
        return new Suggestion(cap(clean(answer.path("table").asString()), MAX_TABLE_TEXT), texts);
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
            repository.reviewTable(tableId, request.status().name(), approved ? text : null, user.username(),
                    approved ? words(text) : null);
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
            repository.reviewColumn(tableId, r.name(), r.status().name(),
                    r.status() == ReviewStatus.APPROVED ? text : null);
            reviewed++;
        }
        audit.record(user.username(), "AI_DESCRIPTION_REVIEWED", "TABLE", tableId, Map.of(
                "table", current.schema() + "." + current.table(),
                "status", request.status() == null ? "UNCHANGED" : request.status().name(),
                "edited", request.description() != null, "columns", reviewed));
        return view(tableId);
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
        parts.addAll(s.columns().values());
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
    static String clean(String text) {
        return text == null ? "" : text.replaceAll("\\p{Cntrl}", " ").replaceAll("\\s+", " ").trim();
    }

    static String cap(String text, int max) {
        return text.length() <= max ? text : text.substring(0, max - 1) + "…";
    }

    private static ApiException notFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "Table not found");
    }
}
