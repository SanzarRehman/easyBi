package com.easybi.knowledge.docs;

import com.easybi.ai.describe.DescriptionService;
import com.easybi.common.ApiException;
import com.easybi.glossary.GlossaryApi.TermRequest;
import com.easybi.glossary.GlossaryApi.TermView;
import com.easybi.glossary.OntologyService;
import com.easybi.glossary.OntologyService.Kind;
import com.easybi.glossary.OntologyService.RuleRequest;
import com.easybi.glossary.TermService;
import com.easybi.graph.relationship.RelationshipModel;
import com.easybi.graph.relationship.RelationshipModel.Relationship;
import com.easybi.graph.relationship.RelationshipModel.State;
import com.easybi.graph.relationship.RelationshipRepository;
import com.easybi.graph.relationship.RelationshipService;
import com.easybi.graph.relationship.RelationshipService.CreateRequest;
import com.easybi.graph.relationship.RelationshipService.ReviewRequest;
import com.easybi.identity.AppUser;
import com.easybi.knowledge.docs.DocumentApi.FactKind;
import com.easybi.knowledge.docs.FactMatcher.Match;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Applies an approved fact, as the steward who approved it:
 * <ul>
 *   <li>TERM: a draft glossary term (it still goes through the glossary's own review);</li>
 *   <li>METRIC: a draft term with its metric rule (formula checked against the table);</li>
 *   <li>TABLE, COLUMN: the description as reviewed (and a column's code meanings);</li>
 *   <li>JOIN: a verified manual relationship, or the approval of the one the scan suggested;</li>
 *   <li>CHANGE: nothing; approving records that it was seen.</li>
 * </ul>
 * Returns what was created or changed ({@code term:12}, {@code table:5}, {@code relationship:40}), or null.
 * Runs inside the caller's transaction.
 */
@Component
class FactApplier {

    private final JdbcClient jdbc;
    private final TermService terms;
    private final OntologyService ontology;
    private final RelationshipService relationships;
    private final RelationshipRepository repository;
    private final JsonMapper json;

    FactApplier(JdbcClient jdbc, TermService terms, OntologyService ontology, RelationshipService relationships,
                RelationshipRepository repository, JsonMapper json) {
        this.jdbc = jdbc;
        this.terms = terms;
        this.ontology = ontology;
        this.relationships = relationships;
        this.repository = repository;
        this.json = json;
    }

    String apply(AppUser user, FactKind kind, JsonNode p, Match match, String source) {
        if (match.problem() != null && kind != FactKind.CHANGE) {
            throw new ApiException(HttpStatus.CONFLICT, match.problem());
        }
        return switch (kind) {
            case TERM -> "term:" + term(user, p, p.path("definition").asString(), source).id();
            case METRIC -> {
                String definition = p.hasNonNull("definition") ? p.path("definition").asString()
                        : "Computed as " + p.path("expression").asString() + " on " + match.table() + ".";
                TermView term = term(user, p, definition, source);
                ontology.saveRule(user, term.id(), new RuleRequest(Kind.METRIC, match.tableId(),
                        p.path("expression").asString(), text(p, "filter"), text(p, "unit")));
                yield "term:" + term.id();
            }
            case TABLE -> {
                jdbc.sql("""
                                update bi_table set ai_description = ?, ai_status = 'APPROVED', ai_reviewed_by = ?,
                                       ai_reviewed_at = now() where id = ? and status = 'ACTIVE'""")
                        .params(DescriptionService.cap(DescriptionService.clean(p.path("description").asString()),
                                1000), user.username(), match.tableId())
                        .update();
                yield "table:" + match.tableId();
            }
            case COLUMN -> {
                List<DescriptionValues> values = new ArrayList<>();
                p.path("values").forEach(v -> values.add(new DescriptionValues(v.path("value").asString(),
                        v.path("meaning").asString())));
                jdbc.sql("""
                                update bi_column set ai_description = ?, ai_status = 'APPROVED', ai_reviewed_by = ?,
                                       ai_reviewed_at = now(), ai_values = coalesce(cast(? as jsonb), ai_values)
                                where id = ?""")
                        .params(DescriptionService.cap(DescriptionService.clean(p.path("description").asString()),
                                500), user.username(), values.isEmpty() ? null : json.writeValueAsString(values),
                                match.columnId())
                        .update();
                yield "column:" + match.columnId();
            }
            case JOIN -> {
                Long to = jdbc.sql("""
                                select t.id from bi_table t where t.schema_id = (select schema_id from bi_table
                                where id = ?) and lower(t.name) = lower(?) and t.status = 'ACTIVE'""")
                        .params(match.tableId(), bare(p.path("toTable").asString())).query(Long.class).optional()
                        .orElseThrow(() -> new ApiException(HttpStatus.CONFLICT, "There is no table “"
                                + p.path("toTable").asString() + "”"));
                List<String> fromColumns = columns(p.path("fromColumns"));
                List<String> toColumns = columns(p.path("toColumns"));
                Optional<Relationship> known = repository.findBySignature(RelationshipModel.signature(
                        canonical(match.tableId()), fromColumns, canonical(to), toColumns));
                if (known.isPresent()) {
                    // A join the scan suggested (or someone rejected) that the document confirms: approve it.
                    if (known.get().state() != State.VERIFIED) {
                        relationships.approve(user, known.get().id(), new ReviewRequest(source));
                    }
                    yield "relationship:" + known.get().id();
                }
                Relationship created = relationships.create(user, new CreateRequest(match.tableId(), fromColumns,
                        to, toColumns, null, source));
                yield "relationship:" + created.id();
            }
            case CHANGE -> null;
        };
    }

    /** Stored like the review screen stores code meanings. */
    record DescriptionValues(String value, String meaning) {
    }

    private String canonical(long tableId) {
        return jdbc.sql("select canonical_id from bi_table where id = ?").param(tableId).query(String.class).single();
    }

    private TermView term(AppUser user, JsonNode p, String definition, String source) {
        List<String> synonyms = new ArrayList<>();
        p.path("synonyms").forEach(s -> synonyms.add(s.asString()));
        return terms.create(user, new TermRequest(null, p.path("name").asString(), definition, null, null, null,
                synonyms, null, source));
    }

    private static List<String> columns(JsonNode node) {
        List<String> names = new ArrayList<>();
        node.forEach(n -> names.add(n.asString()));
        return names;
    }

    /** The table name without a schema prefix. */
    static String bare(String name) {
        String clean = name.strip().replace("\"", "");
        int dot = clean.lastIndexOf('.');
        return dot < 0 ? clean : clean.substring(dot + 1);
    }

    private static String text(JsonNode p, String field) {
        return p.hasNonNull(field) ? p.path(field).asString() : null;
    }
}
