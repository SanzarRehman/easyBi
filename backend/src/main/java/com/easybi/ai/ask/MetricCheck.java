package com.easybi.ai.ask;

import com.easybi.ai.RepairLoop.Invalid;
import com.easybi.dataset.DatasetApi.CalculatedFieldRequest;
import com.easybi.dataset.DatasetApi.DatasetRequest;
import com.easybi.dataset.DatasetApi.FieldRequest;
import com.easybi.dataset.DatasetApi.TableRequest;
import com.easybi.dataset.DatasetModel.Aggregation;
import com.easybi.glossary.GlossaryLookup.MatchedTerm;
import com.easybi.glossary.GlossaryLookup.Semantics;
import com.easybi.query.QueryDefinition;
import com.easybi.query.QueryDefinition.CalculatedField;
import com.easybi.query.QueryDefinition.Filter;
import com.easybi.query.QueryDefinition.Measure;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Approved metrics a question names are computed as stewards defined them, not as the model guesses: the proposed
 * dataset must read the metric's table, its measures must use the columns and aggregate functions of the metric's
 * formula on that table, and the metric's row condition must be applied (as a filter or inside a formula). Columns
 * are compared, not formula text, so an IF around the measure or other spacing still counts.
 */
final class MetricCheck {

    private static final Pattern REFERENCE = Pattern.compile("\\[([^\\[\\]]+)]");
    private static final Pattern AGGREGATE = Pattern.compile("\\b(SUM|AVG|MIN|MAX|COUNT_DISTINCT|COUNT)\\s*\\(",
            Pattern.CASE_INSENSITIVE);
    /** How deep calculated fields that use other calculated fields are followed. */
    private static final int MAX_DEPTH = 5;

    /** An approved metric with a rule: {@code expression} and {@code filter} are over the columns of the table. */
    record Metric(String term, long tableId, String table, String expression, String filter) {

        String definition() {
            return "\"" + term + "\" is " + expression + " over " + table
                    + (filter == null ? "" : ", only rows where " + filter);
        }
    }

    private MetricCheck() {
    }

    /** The METRIC terms among {@code terms} that have a rule on an active table. */
    static List<Metric> metrics(List<MatchedTerm> terms) {
        List<Metric> out = new ArrayList<>();
        for (MatchedTerm t : terms == null ? List.<MatchedTerm>of() : terms) {
            Semantics s = t.semantics();
            if (s != null && "METRIC".equals(s.kind()) && s.tableId() != null && s.expression() != null
                    && !s.expression().isBlank()) {
                out.add(new Metric(t.name(), s.tableId(), s.table(), s.expression().strip(),
                        s.filter() == null || s.filter().isBlank() ? null : s.filter().strip()));
            }
        }
        return out;
    }

    /** The metrics the draft does not compute as defined (empty when it computes all of them). */
    static List<Metric> missed(List<Metric> metrics, DatasetRequest proposal, QueryDefinition query) {
        if (metrics.isEmpty()) {
            return List.of();
        }
        Uses uses = uses(proposal, query);
        List<Metric> missed = new ArrayList<>();
        for (Metric m : metrics) {
            boolean computed = false;
            for (TableRequest t : proposal.tables()) {
                if (t.tableId() != null && t.tableId() == m.tableId() && computes(m, t.alias(), uses)) {
                    computed = true;
                    break;
                }
            }
            if (!computed) {
                missed.add(m);
            }
        }
        return missed;
    }

    /** What to tell the model about the metrics it did not compute as defined. */
    static String problem(List<Metric> missed) {
        StringBuilder text = new StringBuilder("The question uses approved business metrics, which must be computed "
                + "exactly as defined:");
        missed.forEach(m -> text.append("\n- ").append(m.definition()));
        return text.append("\nInclude that table (EasyBi joins it along verified relationships) and compute each "
                + "from those columns of that table, with the same aggregate; apply the condition as a filter or "
                + "inside the formula. Field names in [ ] are the table's column names.").toString();
    }

    private static boolean computes(Metric m, String alias, Uses uses) {
        String prefix = alias.toLowerCase(Locale.ROOT) + ".";
        for (String column : references(m.expression())) {
            if (!uses.measureColumns.contains(prefix + column)) {
                return false;
            }
        }
        if (!uses.functions.containsAll(aggregates(m.expression()))) {
            return false;
        }
        if (m.filter() != null) {
            for (String column : references(m.filter())) {
                if (!uses.measureColumns.contains(prefix + column) && !uses.filterColumns.contains(prefix + column)) {
                    return false;
                }
            }
        }
        return true;
    }

    /** The table columns ("alias.column") measures and filters use, and the aggregate functions of the measures. */
    private record Uses(Set<String> measureColumns, Set<String> filterColumns, Set<String> functions) {
    }

    private static Uses uses(DatasetRequest proposal, QueryDefinition query) {
        Map<String, FieldRequest> fields = new HashMap<>();
        for (FieldRequest f : proposal.fields() == null ? List.<FieldRequest>of() : proposal.fields()) {
            if (f.name() != null) {
                fields.put(f.name().toLowerCase(Locale.ROOT), f);
            }
        }
        Map<String, String> formulas = new HashMap<>();
        for (CalculatedFieldRequest c : proposal.calculatedFields() == null ? List.<CalculatedFieldRequest>of()
                : proposal.calculatedFields()) {
            if (c.name() != null && c.expression() != null) {
                formulas.put(c.name().toLowerCase(Locale.ROOT), c.expression());
            }
        }
        for (CalculatedField c : query.calculatedFields()) {
            if (c.name() != null && c.expression() != null) {
                formulas.put(c.name().toLowerCase(Locale.ROOT), c.expression());
            }
        }
        Uses uses = new Uses(new HashSet<>(), new HashSet<>(), new HashSet<>());
        for (Measure m : query.measures()) {
            if (m.field() == null) {
                if (m.aggregation() == Aggregation.COUNT) {
                    uses.functions.add("COUNT");
                }
                continue;
            }
            FieldRequest field = fields.get(m.field().toLowerCase(Locale.ROOT));
            Aggregation aggregation = m.aggregation() != null ? m.aggregation()
                    : field != null ? field.aggregation() : null;
            if (aggregation != null && aggregation != Aggregation.NONE) {
                uses.functions.add(aggregation.name());
            }
            follow(m.field(), fields, formulas, uses.measureColumns, uses.functions, 0);
        }
        for (Filter f : query.filters()) {
            if (f.field() != null) {
                follow(f.field(), fields, formulas, uses.filterColumns, new HashSet<>(), 0);
            }
        }
        return uses;
    }

    private static void follow(String name, Map<String, FieldRequest> fields, Map<String, String> formulas,
                               Set<String> columns, Set<String> functions, int depth) {
        String key = name.toLowerCase(Locale.ROOT);
        FieldRequest field = fields.get(key);
        if (field != null) {
            if (field.tableAlias() != null && field.column() != null) {
                columns.add(field.tableAlias().toLowerCase(Locale.ROOT) + "." + field.column().toLowerCase(Locale.ROOT));
            }
            return;
        }
        String formula = formulas.get(key);
        if (formula == null || depth >= MAX_DEPTH) {
            return;
        }
        functions.addAll(aggregates(formula));
        for (String reference : references(formula)) {
            follow(reference, fields, formulas, columns, functions, depth + 1);
        }
    }

    static Set<String> references(String formula) {
        Set<String> out = new HashSet<>();
        Matcher m = REFERENCE.matcher(formula == null ? "" : formula);
        while (m.find()) {
            out.add(m.group(1).strip().toLowerCase(Locale.ROOT));
        }
        return out;
    }

    static Set<String> aggregates(String formula) {
        Set<String> out = new HashSet<>();
        Matcher m = AGGREGATE.matcher(formula == null ? "" : formula);
        while (m.find()) {
            out.add(m.group(1).toUpperCase(Locale.ROOT));
        }
        return out;
    }

    /**
     * The metric check of one question: the first draft that misses a metric goes back to the model with the
     * definitions; a later one is accepted with a warning, so a term matched by mistake never blocks the answer.
     */
    static final class Gate {

        static final Gate NONE = new Gate(List.of());

        private final List<Metric> metrics;
        private boolean sentBack;

        Gate(List<Metric> metrics) {
            this.metrics = List.copyOf(metrics);
        }

        /** Warnings for the draft (empty when it computes every metric). */
        synchronized List<String> check(DatasetRequest proposal, QueryDefinition query) {
            List<Metric> missed = missed(metrics, proposal, query);
            if (missed.isEmpty()) {
                return List.of();
            }
            if (!sentBack) {
                sentBack = true;
                throw new Invalid(problem(missed));
            }
            return missed.stream().map(m -> "This answer does not compute " + m.definition()).toList();
        }
    }
}
