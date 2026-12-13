package com.easybi.query;

import com.easybi.dataset.DatasetModel.Aggregation;
import com.easybi.dataset.DatasetModel.FieldFormat;
import java.util.ArrayList;
import java.util.List;

/**
 * A report query definition: the versionable JSON contract the report designer, dashboards and the AI agent use to
 * ask for data. It names dataset fields only, never tables, columns or SQL; the query engine turns it into
 * parameterized, read-only SQL with the caller's row and column security applied.
 *
 * <pre>{@code
 * { "datasetId": 12,
 *   "dimensions": [ { "field": "order_date", "timeGrain": "MONTH" } ],
 *   "measures":   [ { "field": "total_amount", "aggregation": "SUM" },
 *                   { "aggregation": "COUNT" } ],
 *   "filters":    [ { "field": "status", "operator": "IN", "values": ["COMPLETED"] },
 *                   { "field": "order_date", "operator": "RELATIVE_DATE", "values": ["LAST_12_MONTHS"] } ],
 *   "sort":       [ { "field": "total_amount", "direction": "DESC" } ],
 *   "limit": 500 }
 * }</pre>
 *
 * <ul>
 *   <li><b>dimensions</b> (0..50): group-by fields. {@code timeGrain} (DAY, WEEK, MONTH, QUARTER, YEAR) truncates a
 *       date or timestamp field to the start of the period; the result column is a date.</li>
 *   <li><b>measures</b> (0..50): aggregated fields. {@code aggregation} (SUM, AVG, MIN, MAX, COUNT, COUNT_DISTINCT)
 *       overrides the field's default. A measure without {@code field} and with COUNT counts rows. At least one
 *       dimension or measure is required; with dimensions only, the result is their distinct combinations.</li>
 *   <li><b>filters</b> (0..100), all AND-ed, applied to rows before aggregation. Operators and their
 *       {@code values}: EQ, NEQ, GT, GTE, LT, LTE (one value); IN, NOT_IN (1..1000 values); BETWEEN (two values,
 *       inclusive); CONTAINS, STARTS_WITH (one value, case-insensitive text match); IS_NULL, IS_NOT_NULL (none);
 *       RELATIVE_DATE (one of {@link RelativeDates.Period}, date and timestamp fields only). Values are JSON strings,
 *       numbers or booleans and are compared as the field's own type. NEQ and NOT_IN keep empty (null) values.</li>
 *   <li><b>sort</b> (0..10): by a dimension or measure of this query, named by field or by result column name;
 *       {@code direction} ASC (default) or DESC; empty values last. Without sort, rows are ordered by the
 *       dimensions.</li>
 *   <li><b>limit</b>: rows to return, default 500, at most 10,000. The result says when more rows existed.</li>
 *   <li><b>calculatedFields</b> (0..50, optional): ad hoc formulas, usable by name like dataset fields.</li>
 *   <li><b>measures[].modifier</b> (optional): percent of total, running total, rank, previous period and same
 *       period last year comparisons, moving average; computed with window functions over the aggregated rows.</li>
 *   <li><b>having</b> (0..20, optional): conditions on aggregated values, AND-ed.</li>
 *   <li><b>topN</b> (optional): keep the top or bottom N groups, overall or per group, with an optional "Others"
 *       row.</li>
 *   <li><b>totals</b> (optional): also compute the measures at coarser groupings (subtotals and grand totals of a
 *       matrix or table), each by its own secured query; see {@link Totals}.</li>
 * </ul>
 * The backend README documents every option ("Query definitions").
 */
public record QueryDefinition(Long datasetId, List<Dimension> dimensions, List<Measure> measures,
                              List<Filter> filters, List<Sort> sort, Integer limit,
                              List<CalculatedField> calculatedFields, List<HavingFilter> having, TopN topN,
                              Totals totals) {

    public QueryDefinition {
        dimensions = dimensions == null ? List.of() : List.copyOf(dimensions);
        measures = measures == null ? List.of() : List.copyOf(measures);
        filters = filters == null ? List.of() : List.copyOf(filters);
        sort = sort == null ? List.of() : List.copyOf(sort);
        calculatedFields = calculatedFields == null ? List.of() : List.copyOf(calculatedFields);
        having = having == null ? List.of() : List.copyOf(having);
    }

    /** A definition without totals. */
    public QueryDefinition(Long datasetId, List<Dimension> dimensions, List<Measure> measures, List<Filter> filters,
                           List<Sort> sort, Integer limit, List<CalculatedField> calculatedFields,
                           List<HavingFilter> having, TopN topN) {
        this(datasetId, dimensions, measures, filters, sort, limit, calculatedFields, having, topN, null);
    }

    /** A definition without calculated fields, HAVING or top N (the original shape). */
    public QueryDefinition(Long datasetId, List<Dimension> dimensions, List<Measure> measures, List<Filter> filters,
                           List<Sort> sort, Integer limit) {
        this(datasetId, dimensions, measures, filters, sort, limit, null, null, null, null);
    }

    public enum TimeGrain { DAY, WEEK, MONTH, QUARTER, YEAR }

    public enum Operator {
        EQ, NEQ, IN, NOT_IN, GT, GTE, LT, LTE, BETWEEN, CONTAINS, STARTS_WITH, IS_NULL, IS_NOT_NULL, RELATIVE_DATE
    }

    public enum Direction { ASC, DESC }

    public record Dimension(String field, TimeGrain timeGrain) {
    }

    /** {@code modifier} is optional: it turns the aggregated value into a percent of total, running total, etc. */
    public record Measure(String field, Aggregation aggregation, Modifier modifier) {
        public Measure(String field, Aggregation aggregation) {
            this(field, aggregation, null);
        }
    }

    /** What a measure modifier computes from the aggregated measure. */
    public enum ModifierType {
        PERCENT_OF_TOTAL, RUNNING_TOTAL, RANK, DENSE_RANK, MOVING_AVERAGE,
        PREVIOUS_PERIOD_VALUE, PREVIOUS_PERIOD_DIFFERENCE, PREVIOUS_PERIOD_PERCENT_CHANGE,
        LAST_YEAR_VALUE, LAST_YEAR_DIFFERENCE, LAST_YEAR_PERCENT_CHANGE
    }

    /**
     * A measure modifier. {@code along}: the dimension a running total, moving average or period comparison runs
     * along (a field or result column name of a dimension of the query). {@code partitionBy}: dimensions a percent of
     * total or rank is computed within. {@code periods}: the window of a moving average. {@code direction}: DESC
     * (default) ranks the largest value 1.
     */
    public record Modifier(ModifierType type, String along, List<String> partitionBy, Integer periods,
                           Direction direction) {
        public Modifier {
            partitionBy = partitionBy == null ? List.of() : List.copyOf(partitionBy);
        }
    }

    /**
     * An ad hoc calculated field: {@code expression} in the formula language, referenced by {@code name} in
     * dimensions, measures, filters, HAVING, top N and sort. {@code label} and {@code format} are optional.
     */
    public record CalculatedField(String name, String expression, String label, FieldFormat format) {
    }

    /**
     * A condition on an aggregated value. {@code field} is a measure result column of the query (e.g.
     * {@code total_amount__sum}, also with a modifier), or a field aggregated with {@code aggregation} (default: the
     * field's own). Operators: EQ, NEQ, GT, GTE, LT, LTE, BETWEEN, IN, NOT_IN, IS_NULL, IS_NOT_NULL.
     */
    public record HavingFilter(String field, Aggregation aggregation, Operator operator, List<Object> values) {
        public HavingFilter {
            values = values == null ? List.of() : java.util.Collections.unmodifiableList(new ArrayList<>(values));
        }
    }

    public enum TopDirection { TOP, BOTTOM }

    /**
     * Keep the {@code n} groups with the highest (TOP, default) or lowest (BOTTOM) value of {@code field} (resolved
     * as in {@link HavingFilter}), overall or within each combination of the {@code partitionBy} dimensions.
     * {@code others} adds one "Others" row for the rest (one dimension and no partition only).
     */
    public record TopN(String field, Aggregation aggregation, Integer n, TopDirection direction,
                       List<String> partitionBy, Boolean others) {
        public TopN {
            partitionBy = partitionBy == null ? List.of() : List.copyOf(partitionBy);
        }
    }

    /**
     * Totals to compute besides the rows: each grouping lists dimensions of the query (by result column name, such
     * as {@code order_date__month}, or by field name) and gets the measures aggregated by those dimensions only, so a
     * matrix shows subtotals and grand totals that are right for any aggregation (averages, distinct counts, ratios,
     * percent of total), never sums of the rows. An empty grouping is the grand total. Each grouping runs as its own
     * query with the same filters and security; at most {@link Subtotals#MAX_GROUPINGS}.
     */
    public record Totals(List<List<String>> groupings) {
        public Totals {
            groupings = groupings == null ? List.of() : groupings.stream()
                    .map(g -> g == null ? List.<String>of() : List.copyOf(g)).toList();
        }
    }

    /** {@code values} holds JSON scalars (strings, numbers, booleans); nulls and nested values are rejected. */
    public record Filter(String field, Operator operator, List<Object> values) {
        public Filter {
            values = values == null ? List.of() : java.util.Collections.unmodifiableList(new ArrayList<>(values));
        }
    }

    public record Sort(String field, Direction direction) {
    }

    /** The same query with more filters AND-ed on (dashboard filters, AI refinements). */
    public QueryDefinition withExtraFilters(List<Filter> extra) {
        if (extra == null || extra.isEmpty()) {
            return this;
        }
        List<Filter> all = new ArrayList<>(filters);
        all.addAll(extra);
        return new QueryDefinition(datasetId, dimensions, measures, all, sort, limit, calculatedFields, having, topN,
                totals);
    }

    /** The same query with other (or no) totals. */
    public QueryDefinition withTotals(Totals newTotals) {
        return new QueryDefinition(datasetId, dimensions, measures, filters, sort, limit, calculatedFields, having,
                topN, newTotals);
    }

    /**
     * The same query with the time grain of the date dimension on {@code field} replaced (drill down or up). Sort,
     * modifier and top N references to the old result column ({@code field__month}) follow to the new one. Empty when
     * no dimension groups {@code field} by a time grain.
     */
    public java.util.Optional<QueryDefinition> withTimeGrain(String field, TimeGrain grain) {
        if (field == null || grain == null) {
            return java.util.Optional.empty();
        }
        TimeGrain old = dimensions.stream().filter(d -> field.equals(d.field()) && d.timeGrain() != null)
                .map(Dimension::timeGrain).findFirst().orElse(null);
        if (old == null) {
            return java.util.Optional.empty();
        }
        String from = field + "__" + old.name().toLowerCase(java.util.Locale.ROOT);
        String to = field + "__" + grain.name().toLowerCase(java.util.Locale.ROOT);
        java.util.function.UnaryOperator<String> rename = n -> from.equals(n) ? to : n;
        List<Dimension> dims = dimensions.stream()
                .map(d -> field.equals(d.field()) && d.timeGrain() == old ? new Dimension(field, grain) : d).toList();
        List<Measure> ms = measures.stream().map(m -> m.modifier() == null ? m : new Measure(m.field(),
                m.aggregation(), new Modifier(m.modifier().type(), rename.apply(m.modifier().along()),
                        m.modifier().partitionBy().stream().map(rename).toList(), m.modifier().periods(),
                        m.modifier().direction()))).toList();
        List<Sort> sorts = sort.stream().map(s -> new Sort(rename.apply(s.field()), s.direction())).toList();
        TopN top = topN == null || topN.partitionBy() == null ? topN : new TopN(topN.field(), topN.aggregation(),
                topN.n(), topN.direction(), topN.partitionBy().stream().map(rename).toList(), topN.others());
        Totals renamed = totals == null ? null : new Totals(totals.groupings().stream()
                .map(g -> g.stream().map(rename).toList()).toList());
        return java.util.Optional.of(new QueryDefinition(datasetId, dims, ms, filters, sorts, limit,
                calculatedFields, having, top, renamed));
    }

    /** The same query returning at most {@code rows} rows. */
    public QueryDefinition withLimit(Integer rows) {
        return new QueryDefinition(datasetId, dimensions, measures, filters, sort, rows, calculatedFields, having, topN,
                totals);
    }

    /**
     * The same query with the dimension on {@code field} (one without a time grain) grouped by {@code toField}
     * instead (a hierarchy drill). Sort, modifier, top N and totals references to {@code field} follow. Empty when no
     * dimension groups {@code field} without a grain, or when {@code toField} is already another dimension.
     */
    public java.util.Optional<QueryDefinition> withDimensionField(String field, String toField) {
        if (field == null || toField == null
                || dimensions.stream().noneMatch(d -> field.equals(d.field()) && d.timeGrain() == null)) {
            return java.util.Optional.empty();
        }
        if (field.equals(toField)) {
            return java.util.Optional.of(this);
        }
        if (dimensions.stream().anyMatch(d -> toField.equals(d.field()))) {
            return java.util.Optional.empty();
        }
        java.util.function.UnaryOperator<String> rename = n -> field.equals(n) ? toField : n;
        List<Dimension> dims = dimensions.stream()
                .map(d -> field.equals(d.field()) && d.timeGrain() == null ? new Dimension(toField, null) : d).toList();
        List<Measure> ms = measures.stream().map(m -> m.modifier() == null ? m : new Measure(m.field(),
                m.aggregation(), new Modifier(m.modifier().type(), rename.apply(m.modifier().along()),
                        m.modifier().partitionBy().stream().map(rename).toList(), m.modifier().periods(),
                        m.modifier().direction()))).toList();
        List<Sort> sorts = sort.stream().map(s -> new Sort(rename.apply(s.field()), s.direction())).toList();
        TopN top = topN == null ? null : new TopN(topN.field(), topN.aggregation(), topN.n(), topN.direction(),
                topN.partitionBy().stream().map(rename).toList(), topN.others());
        Totals renamed = totals == null ? null : new Totals(totals.groupings().stream()
                .map(g -> g.stream().map(rename).toList()).toList());
        return java.util.Optional.of(new QueryDefinition(datasetId, dims, ms, filters, sorts, limit,
                calculatedFields, having, top, renamed));
    }

    public QueryDefinition withDatasetId(Long id) {
        return new QueryDefinition(id, dimensions, measures, filters, sort, limit, calculatedFields, having, topN,
                totals);
    }
}
