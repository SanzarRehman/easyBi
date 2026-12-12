package com.easybi.glossary;

import com.easybi.audit.AuditService;
import com.easybi.common.ApiException;
import com.easybi.connector.dialect.PostgresDialect;
import com.easybi.dataset.CatalogLookup;
import com.easybi.dataset.CatalogLookup.ColumnInfo;
import com.easybi.dataset.CatalogLookup.TableInfo;
import com.easybi.dataset.DatasetModel.DataKind;
import com.easybi.graph.sync.GraphSyncService;
import com.easybi.identity.AppUser;
import com.easybi.query.formula.FormulaCompiler;
import com.easybi.query.formula.FormulaCompiler.Ref;
import com.easybi.query.formula.FormulaCompiler.Result;
import com.easybi.query.formula.FormulaCompiler.Shape;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * The ontology on top of the glossary: what kind of thing a term names (a concept such as "Process instance", an
 * attribute of one, a metric, a filter), the exact rule behind metrics and filters, written in the formula language
 * over the columns of one table, and how terms relate ("Task PART_OF Process instance"). Ask reads all of it for
 * APPROVED terms. A rule is checked against the table's columns when it is saved.
 */
@Service
public class OntologyService {

    public enum Kind { CONCEPT, ATTRIBUTE, METRIC, FILTER }

    public enum Relation { HAS, PART_OF, IS_A, ATTRIBUTE_OF, MEASURES, RELATED_TO }

    /** What a rule says; {@code table} is "schema.table". */
    public record Rule(long termId, Kind kind, Long tableId, String table, String expression, String filter,
                       String unit, String updatedBy, OffsetDateTime updatedAt) {
    }

    public record RuleRequest(Kind kind, Long tableId, String expression, String filter, String unit) {
    }

    /** {@code ok} with what the formula gives, or the first problem. */
    public record RuleCheck(boolean ok, String message, String type) {
    }

    /** A relation as seen from one term: OUT ("this HAS Task") or IN ("Task PART_OF this"). */
    public record TermRelation(long id, Relation relation, String direction, long termId, String termKey,
                               String termName, String termStatus) {
    }

    public record RelationRequest(Long toTermId, Relation relation) {
    }

    public record TermOntology(long termId, Rule rule, List<TermRelation> relations) {
    }

    static final int MAX_FORMULA = 4000;
    static final int MAX_UNIT = 40;

    private final JdbcClient jdbc;
    private final CatalogLookup catalog;
    private final AuditService audit;
    private final GraphSyncService graph;

    public OntologyService(JdbcClient jdbc, CatalogLookup catalog, AuditService audit, GraphSyncService graph) {
        this.jdbc = jdbc;
        this.catalog = catalog;
        this.audit = audit;
        this.graph = graph;
    }

    public TermOntology of(long termId) {
        requireTerm(termId);
        return new TermOntology(termId, rule(termId).orElse(null), relations(termId));
    }

    public Optional<Rule> rule(long termId) {
        return jdbc.sql("""
                        select r.*, s.name || '.' || t.name as table_label from glossary_term_rule r
                        left join bi_table t on t.id = r.table_id left join bi_schema s on s.id = t.schema_id
                        where r.term_id = ?""")
                .param(termId)
                .query((rs, i) -> new Rule(rs.getLong("term_id"), Kind.valueOf(rs.getString("kind")),
                        (Long) rs.getObject("table_id", Long.class), rs.getString("table_label"),
                        rs.getString("expression"), rs.getString("filter"), rs.getString("unit"),
                        rs.getString("updated_by"), rs.getObject("updated_at", OffsetDateTime.class)))
                .optional();
    }

    public Rule saveRule(AppUser user, long termId, RuleRequest request) {
        requireTerm(termId);
        RuleRequest clean = check(request);
        jdbc.sql("""
                        insert into glossary_term_rule (term_id, kind, table_id, expression, filter, unit, updated_by)
                        values (?, ?, ?, ?, ?, ?, ?)
                        on conflict (term_id) do update set kind = excluded.kind, table_id = excluded.table_id,
                            expression = excluded.expression, filter = excluded.filter, unit = excluded.unit,
                            updated_by = excluded.updated_by, updated_at = now()""")
                .params(termId, clean.kind().name(), clean.tableId(), clean.expression(), clean.filter(),
                        clean.unit(), user.username())
                .update();
        audit.record(user.username(), "GLOSSARY_TERM_RULE_SAVED", "GLOSSARY_TERM", termId, Map.of(
                "kind", clean.kind().name(), "table", clean.tableId() == null ? "" : clean.tableId(),
                "expression", clean.expression() == null ? "" : clean.expression()));
        graph.requestPartition(GlossaryGraphContributor.PARTITION, user.username());
        return rule(termId).orElseThrow();
    }

    public void deleteRule(AppUser user, long termId) {
        requireTerm(termId);
        int n = jdbc.sql("delete from glossary_term_rule where term_id = ?").param(termId).update();
        if (n == 0) {
            throw new ApiException(HttpStatus.NOT_FOUND, "This term has no rule");
        }
        audit.record(user.username(), "GLOSSARY_TERM_RULE_REMOVED", "GLOSSARY_TERM", termId, Map.of());
        graph.requestPartition(GlossaryGraphContributor.PARTITION, user.username());
    }

    /** Checks a rule without saving it. */
    public RuleCheck checkOnly(RuleRequest request) {
        try {
            RuleRequest clean = check(request);
            if (clean.expression() == null) {
                return new RuleCheck(true, "Nothing to compute: a " + clean.kind().name().toLowerCase(Locale.ROOT)
                        + " has no formula", null);
            }
            Result result = compile(table(clean.tableId()), clean.expression());
            return new RuleCheck(true, clean.kind() == Kind.METRIC ? "An aggregate giving "
                    + result.type().name().toLowerCase(Locale.ROOT) : "A condition on each row", result.type().name());
        } catch (ApiException e) {
            return new RuleCheck(false, e.getMessage(), null);
        }
    }

    /** Validates and normalizes a rule: 400 with a clear message when the formula does not fit the table. */
    RuleRequest check(RuleRequest request) {
        if (request == null || request.kind() == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Choose what kind of thing the term names");
        }
        Kind kind = request.kind();
        String expression = blankToNull(request.expression());
        String filter = blankToNull(request.filter());
        String unit = blankToNull(request.unit());
        if (unit != null && unit.length() > MAX_UNIT) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Keep the unit to " + MAX_UNIT + " characters");
        }
        if (kind == Kind.CONCEPT || kind == Kind.ATTRIBUTE) {
            if (expression != null || filter != null) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "Only metrics and filters have a formula");
            }
            if (request.tableId() != null) {
                table(request.tableId());
            }
            return new RuleRequest(kind, request.tableId(), null, null, unit);
        }
        if (request.tableId() == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Choose the table the " + kind.name().toLowerCase(Locale.ROOT)
                    + " is computed on");
        }
        if (expression == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, kind == Kind.METRIC
                    ? "Write the metric's formula, e.g. AVG(DATEDIFF('minute', [start_time], [end_time]))"
                    : "Write the filter's condition, e.g. [status] = 'FAILED'");
        }
        if (kind == Kind.FILTER && filter != null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "A filter is its condition; leave the extra filter empty");
        }
        if (expression.length() > MAX_FORMULA || (filter != null && filter.length() > MAX_FORMULA)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Keep formulas to " + MAX_FORMULA + " characters");
        }
        TableInfo table = table(request.tableId());
        Result main = compile(table, expression);
        if (kind == Kind.METRIC && main.shape() != Shape.AGGREGATE) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "A metric's formula aggregates rows, e.g. SUM([amount]) or "
                    + "COUNT(); this one gives a value per row");
        }
        if (kind == Kind.FILTER) {
            requireCondition(main, "The filter");
        }
        if (filter != null) {
            requireCondition(compile(table, filter), "The metric's filter");
        }
        return new RuleRequest(kind, table.id(), expression, filter, unit);
    }

    private static void requireCondition(Result result, String what) {
        if (result.shape() == Shape.AGGREGATE || result.type() != DataKind.BOOLEAN) {
            throw new ApiException(HttpStatus.BAD_REQUEST, what + " must be a condition on each row, e.g. "
                    + "[status] = 'FAILED' AND [amount] > 0");
        }
    }

    private TableInfo table(Long tableId) {
        TableInfo table = catalog.table(tableId).orElseThrow(() -> new ApiException(HttpStatus.BAD_REQUEST,
                "Table " + tableId + " is not in the catalog"));
        if (!table.active()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, table.schema() + "." + table.name()
                    + " no longer exists in the source");
        }
        return table;
    }

    /** Compiles a formula whose fields are the table's columns (validation only: nothing runs). */
    static Result compile(TableInfo table, String formula) {
        PostgresDialect d = PostgresDialect.INSTANCE;
        int[] params = {0};
        FormulaCompiler.Scope scope = new FormulaCompiler.Scope() {
            @Override
            public Ref resolve(String name) {
                for (ColumnInfo c : table.columns()) {
                    if (c.name().equals(name)) {
                        return new Ref.Column(c.name(), "t." + d.quote(c.name()), DataKind.of(c.dataType()), false,
                                "t");
                    }
                }
                for (ColumnInfo c : table.columns()) {
                    if (c.name().equalsIgnoreCase(name)) {
                        return new Ref.Column(c.name(), "t." + d.quote(c.name()), DataKind.of(c.dataType()), false,
                                "t");
                    }
                }
                return null;
            }

            @Override
            public String bind(Object value) {
                return ":p" + (++params[0]);
            }
        };
        try {
            return FormulaCompiler.compile(formula, scope, d, LocalDate.now());
        } catch (ApiException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, e.getMessage() + " (columns of " + table.schema() + "."
                    + table.name() + ")");
        }
    }

    // ---- Relations -----------------------------------------------------------------------------------------------

    public List<TermRelation> relations(long termId) {
        List<TermRelation> out = new ArrayList<>();
        jdbc.sql("""
                        select r.id, r.relation, 'OUT' as direction, t.id as term_id, t.key, t.name, t.status
                        from glossary_term_relation r join glossary_term t on t.id = r.to_term_id
                        where r.from_term_id = :id
                        union all
                        select r.id, r.relation, 'IN', t.id, t.key, t.name, t.status
                        from glossary_term_relation r join glossary_term t on t.id = r.from_term_id
                        where r.to_term_id = :id
                        order by 3 desc, 2, 6""")
                .param("id", termId)
                .query(rs -> {
                    out.add(new TermRelation(rs.getLong("id"), Relation.valueOf(rs.getString("relation")),
                            rs.getString("direction"), rs.getLong("term_id"), rs.getString("key"),
                            rs.getString("name"), rs.getString("status")));
                });
        return out;
    }

    public TermRelation relate(AppUser user, long termId, RelationRequest request) {
        requireTerm(termId);
        if (request == null || request.toTermId() == null || request.relation() == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Choose the other term and how they relate");
        }
        if (request.toTermId() == termId) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "A term cannot relate to itself");
        }
        requireTerm(request.toTermId());
        long id;
        try {
            id = jdbc.sql("""
                            insert into glossary_term_relation (from_term_id, to_term_id, relation, created_by)
                            values (?, ?, ?, ?) returning id""")
                    .params(termId, request.toTermId(), request.relation().name(), user.username())
                    .query(Long.class).single();
        } catch (DuplicateKeyException e) {
            throw new ApiException(HttpStatus.CONFLICT, "These terms are related this way already");
        }
        audit.record(user.username(), "GLOSSARY_TERM_RELATED", "GLOSSARY_TERM", termId, Map.of(
                "relation", request.relation().name(), "to", request.toTermId()));
        graph.requestPartition(GlossaryGraphContributor.PARTITION, user.username());
        return relations(termId).stream().filter(r -> r.id() == id).findFirst().orElseThrow();
    }

    public void unrelate(AppUser user, long relationId) {
        Long from = jdbc.sql("select from_term_id from glossary_term_relation where id = ?").param(relationId)
                .query(Long.class).optional()
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Relation not found"));
        jdbc.sql("delete from glossary_term_relation where id = ?").param(relationId).update();
        audit.record(user.username(), "GLOSSARY_TERM_UNRELATED", "GLOSSARY_TERM", from,
                Map.of("relation", relationId));
        graph.requestPartition(GlossaryGraphContributor.PARTITION, user.username());
    }

    private void requireTerm(long termId) {
        if (jdbc.sql("select count(*) from glossary_term where id = ?").param(termId).query(Long.class).single()
                == 0) {
            throw new ApiException(HttpStatus.NOT_FOUND, "Term not found");
        }
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }
}
