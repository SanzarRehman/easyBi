package com.easybi.query;

import com.easybi.dataset.DatasetModel.Aggregation;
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
 * </ul>
 */
public record QueryDefinition(Long datasetId, List<Dimension> dimensions, List<Measure> measures,
                              List<Filter> filters, List<Sort> sort, Integer limit) {

    public QueryDefinition {
        dimensions = dimensions == null ? List.of() : List.copyOf(dimensions);
        measures = measures == null ? List.of() : List.copyOf(measures);
        filters = filters == null ? List.of() : List.copyOf(filters);
        sort = sort == null ? List.of() : List.copyOf(sort);
    }

    public enum TimeGrain { DAY, WEEK, MONTH, QUARTER, YEAR }

    public enum Operator {
        EQ, NEQ, IN, NOT_IN, GT, GTE, LT, LTE, BETWEEN, CONTAINS, STARTS_WITH, IS_NULL, IS_NOT_NULL, RELATIVE_DATE
    }

    public enum Direction { ASC, DESC }

    public record Dimension(String field, TimeGrain timeGrain) {
    }

    public record Measure(String field, Aggregation aggregation) {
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
        return new QueryDefinition(datasetId, dimensions, measures, all, sort, limit);
    }

    public QueryDefinition withDatasetId(Long id) {
        return new QueryDefinition(id, dimensions, measures, filters, sort, limit);
    }
}
