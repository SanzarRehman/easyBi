package com.easybi.ai.eval;

import com.easybi.ai.eval.DraftShape.FieldRef;
import com.easybi.ai.eval.GoldSet.Expected;
import com.easybi.ai.eval.GoldSet.ExpectedResult;
import com.easybi.dataset.DatasetModel.Aggregation;
import com.easybi.query.QueryDefinition;
import com.easybi.query.QueryDefinition.CalculatedField;
import com.easybi.query.QueryDefinition.ModifierType;
import com.easybi.query.QueryDefinition.Operator;
import com.easybi.query.QueryDefinition.TimeGrain;
import com.easybi.query.QueryDefinition.TopDirection;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiPredicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Scores an Ask draft against a gold question, at the level of the structured definition. Every part of the
 * definition is a component (dimensions, measures, filters, having, topN, calculated): its items are matched one to
 * one (greedily), giving precision, recall and F1. The definition score is the mean F1 of the components that are
 * expected or drafted; an exact match needs every such component at F1 1 and every expected table. Fields are
 * compared by the source columns behind them, so the model's own field names do not matter.
 *
 * <p>Matching rules: a dimension needs the column and the same time grain; a measure the aggregation, the column
 * (none expected: any count of rows) and the same modifier; a filter the column, an equivalent operator (EQ = IN
 * and NEQ = NOT_IN with one value) and, when the gold set lists them, the same values (ignoring case and order);
 * a HAVING condition the aggregation, column, operator and values (numerically when both are numbers); top N the
 * same n, direction and per-group choice, or a sort on a measure in that direction with that limit; a calculated
 * field the expected columns among those its formula reads, and the same kind (aggregate or not).
 */
public final class EvalScorer {

    public static final List<String> COMPONENTS = List.of("dimensions", "measures", "filters", "having", "topN",
            "calculated");
    static final int MAX_FORMULA_DEPTH = 10;
    private static final Pattern REFERENCE = Pattern.compile("\\[([^\\]]+)]");
    private static final Pattern AGGREGATE = Pattern.compile(
            "(?i)\\b(SUM|AVG|MIN|MAX|COUNT|COUNT_DISTINCT)\\s*\\(");
    private static final Pattern RESULT_COLUMN = Pattern.compile(
            "(.+)__(sum|avg|min|max|count_distinct|count)(__[a-z_]+)?");

    private EvalScorer() {
    }

    /** Matched items of one component. */
    public record Component(int expected, int drafted, int matched) {
        public double precision() {
            return drafted == 0 ? (expected == 0 ? 1 : 0) : (double) matched / drafted;
        }

        public double recall() {
            return expected == 0 ? (drafted == 0 ? 1 : 0) : (double) matched / expected;
        }

        public double f1() {
            double p = precision();
            double r = recall();
            return p + r == 0 ? 0 : 2 * p * r / (p + r);
        }

        boolean scored() {
            return expected > 0 || drafted > 0;
        }
    }

    public record Score(double tableRecall, double definitionScore, boolean exactMatch,
                        Map<String, Component> components) {
    }

    // ---- items: the comparable form of a draft and of an expectation -------------------------------------------

    record DimItem(Set<String> columns, TimeGrain grain) {
    }

    record MeasureItem(Set<String> columns, Aggregation aggregation, ModifierType modifier) {
    }

    record FilterItem(Set<String> columns, Operator operator, List<String> values) {
    }

    /** {@code aggregate} null (expected only): either kind. */
    record CalcItem(Set<String> columns, Boolean aggregate) {
    }

    record HavingItem(Set<String> columns, Aggregation aggregation, Operator operator, List<String> values) {
    }

    record TopItem(Integer n, TopDirection direction, boolean perGroup) {
    }

    public static Score score(Expected expected, QueryDefinition query, DraftShape baseShape, boolean strictSchema) {
        DraftShape shape = withQueryFormulas(baseShape, query);
        Resolver r = new Resolver(shape, strictSchema);
        Map<String, Component> components = new LinkedHashMap<>();

        List<DimItem> dims = new ArrayList<>();
        Set<String> usedFields = new LinkedHashSet<>();
        for (QueryDefinition.Dimension d : query.dimensions()) {
            usedFields.add(d.field());
            dims.add(new DimItem(r.columns(d.field()), d.timeGrain()));
        }
        components.put("dimensions", match(expected.dimensions().stream()
                .map(e -> new DimItem(Set.of(r.norm(e.column())), e.timeGrain())).toList(), dims,
                (e, d) -> d.columns().containsAll(e.columns()) && e.grain() == d.grain()));

        // Measures over calculated fields are optional here: they count when they match an expected measure (an
        // average of a formula over one column, say) and are otherwise scored as calculated fields only.
        List<MeasureItem> measures = new ArrayList<>();
        List<MeasureItem> optional = new ArrayList<>();
        for (QueryDefinition.Measure m : query.measures()) {
            usedFields.add(m.field());
            FieldRef ref = r.ref(m.field());
            ModifierType modifier = m.modifier() == null ? null : m.modifier().type();
            if (ref != null && ref.calculated()) {
                Aggregation agg = r.aggregate(ref) ? r.aggregateFunction(ref)
                        : m.aggregation() != null && m.aggregation() != Aggregation.NONE ? m.aggregation()
                        : ref.defaultAggregation() != null && ref.defaultAggregation() != Aggregation.NONE
                        ? ref.defaultAggregation() : Aggregation.SUM;
                optional.add(new MeasureItem(r.columns(m.field()), agg, modifier));
                continue;
            }
            Aggregation agg = m.aggregation() != null && m.aggregation() != Aggregation.NONE ? m.aggregation()
                    : ref != null && ref.defaultAggregation() != null && ref.defaultAggregation() != Aggregation.NONE
                    ? ref.defaultAggregation() : Aggregation.COUNT;
            measures.add(new MeasureItem(m.field() == null ? Set.of() : r.columns(m.field()), agg, modifier));
        }
        List<MeasureItem> expectedMeasures = expected.measures().stream()
                .map(e -> new MeasureItem(e.column() == null ? Set.of() : Set.of(r.norm(e.column())), e.aggregation(),
                        e.modifier())).toList();
        components.put("measures", matchWithOptional(expectedMeasures, measures, optional,
                EvalScorer::measureMatches));

        List<FilterItem> filters = new ArrayList<>();
        for (QueryDefinition.Filter f : query.filters()) {
            usedFields.add(f.field());
            filters.add(new FilterItem(r.columns(f.field()), f.operator(), strings(f.values())));
        }
        components.put("filters", match(expected.filters().stream()
                .map(e -> new FilterItem(Set.of(r.norm(e.column())), e.operator(), e.values())).toList(), filters,
                (e, d) -> d.columns().containsAll(e.columns()) && sameOperator(e, d)
                        && (e.values() == null || sameValues(e.values(), d.values(), false))));

        List<HavingItem> having = new ArrayList<>();
        for (QueryDefinition.HavingFilter h : query.having()) {
            usedFields.add(h.field());
            MeasureItem m = r.measureColumn(h.field(), h.aggregation());
            having.add(new HavingItem(m.columns(), m.aggregation(), h.operator(), strings(h.values())));
        }
        components.put("having", match(expected.having().stream()
                .map(e -> new HavingItem(e.column() == null ? Set.of() : Set.of(r.norm(e.column())), e.aggregation(),
                        e.operator(), e.values())).toList(), having,
                (e, d) -> e.aggregation() == d.aggregation() && d.columns().containsAll(e.columns())
                        && canonical(e.operator(), e.values()) == canonical(d.operator(), d.values())
                        && (e.values() == null || sameValues(e.values(), d.values(), true))));

        components.put("topN", topN(expected.topN(), query, r, usedFields));

        List<CalcItem> calcs = new ArrayList<>();
        query.sort().forEach(s -> usedFields.add(s.field()));
        for (String name : usedFields) {
            FieldRef ref = r.ref(name);
            if (ref != null && ref.calculated()) {
                calcs.add(new CalcItem(r.columns(name), r.aggregate(ref)));
            }
        }
        components.put("calculated", match(expected.calculated().stream()
                .map(e -> new CalcItem(e.columns().stream().map(r::norm)
                        .collect(java.util.stream.Collectors.toSet()), e.aggregate())).toList(), calcs,
                (e, d) -> d.columns().containsAll(e.columns())
                        && (e.aggregate() == null || e.aggregate().equals(d.aggregate()))));

        double tableRecall = recall(expected.tables(), shape.tables(), strictSchema);
        List<Component> scored = components.values().stream().filter(Component::scored).toList();
        double definition = scored.isEmpty() ? 1 : scored.stream().mapToDouble(Component::f1).average().orElse(0);
        boolean exact = tableRecall == 1 && scored.stream().allMatch(c -> c.f1() == 1);
        return new Score(tableRecall, definition, exact, components);
    }

    private static boolean measureMatches(MeasureItem e, MeasureItem d) {
        if (e.modifier() != d.modifier()) {
            return false;
        }
        if (e.columns().isEmpty()) {
            return e.aggregation() == Aggregation.COUNT && d.aggregation() == Aggregation.COUNT;
        }
        return e.aggregation() == d.aggregation() && d.columns().containsAll(e.columns());
    }

    private static Component topN(GoldSet.TopN expected, QueryDefinition query, Resolver r, Set<String> usedFields) {
        TopItem drafted = null;
        if (query.topN() != null) {
            usedFields.add(query.topN().field());
            drafted = new TopItem(query.topN().n(), query.topN().direction() == null ? TopDirection.TOP
                    : query.topN().direction(), !query.topN().partitionBy().isEmpty());
        }
        if (expected == null) {
            return new Component(0, drafted == null ? 0 : 1, 0);
        }
        TopItem want = new TopItem(expected.n(), expected.direction() == null ? TopDirection.TOP
                : expected.direction(), Boolean.TRUE.equals(expected.perGroup()));
        if (drafted != null) {
            return new Component(1, 1, want.equals(drafted) ? 1 : 0);
        }
        // "Top 5" answered with a sort on a measure and a limit of 5.
        if (!want.perGroup() && query.limit() != null && query.limit().equals(want.n()) && !query.sort().isEmpty()) {
            QueryDefinition.Sort s = query.sort().getFirst();
            TopDirection direction = s.direction() == QueryDefinition.Direction.DESC ? TopDirection.TOP
                    : TopDirection.BOTTOM;
            boolean onMeasure = r.isMeasure(s.field(), query);
            return new Component(1, 1, onMeasure && direction == want.direction() ? 1 : 0);
        }
        return new Component(1, 0, 0);
    }

    // ---- result checks --------------------------------------------------------------------------------------

    /** Whether the executed result passes the gold set's checks; null when it has none. */
    public static Boolean resultMatches(ExpectedResult expected, List<List<Object>> rows) {
        if (expected == null) {
            return null;
        }
        int count = rows.size();
        if (expected.rowCount() != null && count != expected.rowCount()) {
            return false;
        }
        if (expected.minRows() != null && count < expected.minRows()
                || expected.maxRows() != null && count > expected.maxRows()) {
            return false;
        }
        if (expected.scalar() != null) {
            double tolerance = expected.tolerance() == null ? 0.01 : expected.tolerance();
            boolean found = !rows.isEmpty() && rows.getFirst().stream().map(EvalScorer::number)
                    .filter(Objects::nonNull).anyMatch(v -> Math.abs(v - expected.scalar()) <= tolerance);
            if (!found) {
                return false;
            }
        }
        for (String value : expected.containsValues()) {
            boolean found = rows.stream().flatMap(List::stream).anyMatch(cell -> sameValue(value, cell));
            if (!found) {
                return false;
            }
        }
        return true;
    }

    static Double number(Object cell) {
        if (cell instanceof Number n) {
            return n.doubleValue();
        }
        if (cell instanceof String s) {
            try {
                return new BigDecimal(s.trim()).doubleValue();
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return null;
    }

    private static boolean sameValue(String expected, Object cell) {
        if (cell == null) {
            return false;
        }
        Double a = number(expected);
        Double b = number(cell);
        if (a != null && b != null) {
            return Math.abs(a - b) < 1e-9;
        }
        return expected.equalsIgnoreCase(String.valueOf(cell));
    }

    // ---- retrieval -------------------------------------------------------------------------------------------

    /** Share of the expected tables among {@code found} ({@code schema.table} or {@code table}). */
    public static double recall(Collection<String> expected, Collection<String> found, boolean strictSchema) {
        if (expected.isEmpty()) {
            return 1;
        }
        // Strict: an expected table with a schema must match it; one written without a schema matches any.
        Set<String> have = new HashSet<>();
        found.forEach(t -> {
            have.add(tableKey(t, strictSchema));
            have.add(tableKey(t, false));
        });
        long hits = expected.stream().filter(t -> have.contains(tableKey(t, strictSchema))).count();
        return (double) hits / expected.size();
    }

    static String tableKey(String table, boolean strictSchema) {
        String t = table.toLowerCase(Locale.ROOT);
        if (strictSchema) {
            return t;
        }
        int dot = t.lastIndexOf('.');
        return dot < 0 ? t : t.substring(dot + 1);
    }

    /** A column reference as compared: {@code table.column}, or {@code schema.table.column} when strict. */
    static String columnKey(String column, boolean strictSchema) {
        String c = column.toLowerCase(Locale.ROOT);
        if (strictSchema) {
            return c;
        }
        String[] parts = c.split("\\.");
        return parts.length <= 2 ? c : parts[parts.length - 2] + "." + parts[parts.length - 1];
    }

    // ---- matching ---------------------------------------------------------------------------------------------

    static <T> Component match(List<T> expected, List<T> drafted, BiPredicate<T, T> matches) {
        return matchIndexed(expected, drafted, (e, d) -> matches.test(expected.get(e), drafted.get(d)));
    }

    /**
     * As {@link #match}, with {@code optional} drafted items that are only counted as drafted when they match an
     * expected item left over by the regular ones.
     */
    static <T> Component matchWithOptional(List<T> expected, List<T> drafted, List<T> optional,
                                           BiPredicate<T, T> matches) {
        boolean[] usedExpected = new boolean[expected.size()];
        boolean[] usedDrafted = new boolean[drafted.size()];
        int matched = 0;
        for (int e = 0; e < expected.size(); e++) {
            for (int d = 0; d < drafted.size(); d++) {
                if (!usedDrafted[d] && matches.test(expected.get(e), drafted.get(d))) {
                    usedDrafted[d] = true;
                    usedExpected[e] = true;
                    matched++;
                    break;
                }
            }
        }
        int optionalMatched = 0;
        boolean[] usedOptional = new boolean[optional.size()];
        for (int e = 0; e < expected.size(); e++) {
            for (int o = 0; o < optional.size() && !usedExpected[e]; o++) {
                if (!usedOptional[o] && matches.test(expected.get(e), optional.get(o))) {
                    usedOptional[o] = true;
                    usedExpected[e] = true;
                    optionalMatched++;
                }
            }
        }
        return new Component(expected.size(), drafted.size() + optionalMatched, matched + optionalMatched);
    }

    static Component matchIndexed(List<?> expected, List<?> drafted, BiPredicate<Integer, Integer> matches) {
        boolean[] used = new boolean[drafted.size()];
        int matched = 0;
        for (int e = 0; e < expected.size(); e++) {
            for (int d = 0; d < drafted.size(); d++) {
                if (!used[d] && matches.test(e, d)) {
                    used[d] = true;
                    matched++;
                    break;
                }
            }
        }
        return new Component(expected.size(), drafted.size(), matched);
    }

    private static boolean sameOperator(FilterItem e, FilterItem d) {
        return canonical(e.operator(), e.values()) == canonical(d.operator(), d.values());
    }

    /** EQ and IN with one value are the same condition, and so are NEQ and NOT_IN with one value. */
    static Operator canonical(Operator operator, List<String> values) {
        boolean single = values != null && values.size() == 1;
        if (operator == Operator.IN && single) {
            return Operator.EQ;
        }
        if (operator == Operator.NOT_IN && single) {
            return Operator.NEQ;
        }
        return operator;
    }

    static boolean sameValues(List<String> expected, List<String> drafted, boolean numeric) {
        if (expected.size() != drafted.size()) {
            return false;
        }
        List<String> rest = new ArrayList<>(drafted);
        for (String e : expected) {
            String hit = null;
            for (String d : rest) {
                Double a = numeric ? number(e) : null;
                Double b = numeric ? number(d) : null;
                if (a != null && b != null ? Math.abs(a - b) < 1e-9 : e.equalsIgnoreCase(d)) {
                    hit = d;
                    break;
                }
            }
            if (hit == null) {
                return false;
            }
            rest.remove(hit);
        }
        return true;
    }

    static List<String> strings(List<Object> values) {
        return values.stream().map(v -> v == null ? null : v instanceof BigDecimal b ? b.toPlainString()
                : String.valueOf(v)).toList();
    }

    /** The shape plus the query's ad hoc calculated fields (they hide dataset fields of the same name). */
    static DraftShape withQueryFormulas(DraftShape shape, QueryDefinition query) {
        Map<String, FieldRef> extra = new LinkedHashMap<>();
        for (CalculatedField c : query.calculatedFields()) {
            if (c.name() != null && c.expression() != null) {
                extra.put(c.name(), FieldRef.formula(c.expression(), null));
            }
        }
        return shape.with(extra);
    }

    /** Resolves field names of a draft to source columns, following formulas. */
    static final class Resolver {
        private final DraftShape shape;
        private final boolean strict;

        Resolver(DraftShape shape, boolean strict) {
            this.shape = shape;
            this.strict = strict;
        }

        String norm(String column) {
            return columnKey(column, strict);
        }

        FieldRef ref(String name) {
            return shape.field(name);
        }

        Set<String> columns(String name) {
            Set<String> out = new LinkedHashSet<>();
            collect(name, out, 0);
            return out;
        }

        private void collect(String name, Set<String> out, int depth) {
            FieldRef ref = shape.field(name);
            if (ref == null || depth > MAX_FORMULA_DEPTH) {
                return;
            }
            if (!ref.calculated()) {
                // Both forms, so an expected column without a schema matches in strict mode too.
                ref.columns().forEach(c -> {
                    out.add(norm(c));
                    out.add(columnKey(c, false));
                });
                return;
            }
            Matcher m = REFERENCE.matcher(ref.expression());
            while (m.find()) {
                collect(m.group(1).trim(), out, depth + 1);
            }
        }

        boolean aggregate(FieldRef ref) {
            return aggregate(ref, 0);
        }

        /**
         * The aggregate function of an aggregate formula when it uses only one kind (AVG([d]) / 60000 is an AVG);
         * NONE when it mixes several (a ratio of a SUM to a COUNT).
         */
        Aggregation aggregateFunction(FieldRef ref) {
            Set<String> functions = new HashSet<>();
            functions(ref, functions, 0);
            return functions.size() == 1 ? Aggregation.valueOf(functions.iterator().next()) : Aggregation.NONE;
        }

        private void functions(FieldRef ref, Set<String> out, int depth) {
            if (ref == null || !ref.calculated() || depth > MAX_FORMULA_DEPTH) {
                return;
            }
            Matcher m = AGGREGATE.matcher(ref.expression());
            while (m.find()) {
                out.add(m.group(1).toUpperCase(Locale.ROOT));
            }
            Matcher refs = REFERENCE.matcher(ref.expression());
            while (refs.find()) {
                functions(shape.field(refs.group(1).trim()), out, depth + 1);
            }
        }

        private boolean aggregate(FieldRef ref, int depth) {
            if (ref == null || !ref.calculated() || depth > MAX_FORMULA_DEPTH) {
                return false;
            }
            if (AGGREGATE.matcher(ref.expression()).find()) {
                return true;
            }
            Matcher m = REFERENCE.matcher(ref.expression());
            while (m.find()) {
                if (aggregate(shape.field(m.group(1).trim()), depth + 1)) {
                    return true;
                }
            }
            return false;
        }

        /**
         * A HAVING or top N target: a measure result column ({@code row_count}, {@code <field>__<aggregation>},
         * with an optional modifier suffix) or a field with an aggregation (default: the field's own, else COUNT).
         */
        MeasureItem measureColumn(String name, Aggregation aggregation) {
            if (name == null || "row_count".equals(name)) {
                return new MeasureItem(Set.of(), Aggregation.COUNT, null);
            }
            if (shape.field(name) == null) {
                Matcher m = RESULT_COLUMN.matcher(name);
                if (m.matches() && shape.field(m.group(1)) != null) {
                    return new MeasureItem(columns(m.group(1)),
                            Aggregation.valueOf(m.group(2).toUpperCase(Locale.ROOT)), null);
                }
            }
            FieldRef ref = shape.field(name);
            Aggregation agg = aggregation != null && aggregation != Aggregation.NONE ? aggregation
                    : ref != null && aggregate(ref) ? Aggregation.NONE
                    : ref != null && ref.defaultAggregation() != null && ref.defaultAggregation() != Aggregation.NONE
                    ? ref.defaultAggregation() : Aggregation.COUNT;
            return new MeasureItem(columns(name), agg, null);
        }

        /** True when a sort names a measure of the query (by field or result column). */
        boolean isMeasure(String field, QueryDefinition query) {
            if (field == null) {
                return false;
            }
            if ("row_count".equals(field) || RESULT_COLUMN.matcher(field).matches()) {
                return true;
            }
            boolean dimension = query.dimensions().stream().anyMatch(d -> field.equals(d.field()));
            return !dimension && query.measures().stream().anyMatch(m -> field.equals(m.field()));
        }
    }
}
