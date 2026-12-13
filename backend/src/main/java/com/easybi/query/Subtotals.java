package com.easybi.query;

import com.easybi.common.ApiError;
import com.easybi.common.ApiErrorsException;
import com.easybi.query.QueryCompiler.ResultColumn;
import com.easybi.query.QueryDefinition.Dimension;
import com.easybi.query.QueryDefinition.Measure;
import com.easybi.query.QueryDefinition.Modifier;
import com.easybi.query.QueryDefinition.ModifierType;
import com.easybi.query.QueryDefinition.Totals;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import org.springframework.http.HttpStatus;

/**
 * Plans the queries behind {@link Totals}: for each grouping, the report's query with only the grouped dimensions,
 * the same measures, filters and calculated fields, so the database aggregates every subtotal itself (an average of
 * a region is the average of its rows, not of its months). Pure: no database access.
 *
 * <p>Measure modifiers at a coarser level: a percent of total keeps the partitions still grouped by (the grand total
 * is 100%); a running total along a dimension that is folded away is the plain total; ranks, moving averages and
 * period comparisons have no meaning without their dimension and are left empty. HAVING, top N and sort are not
 * applied to totals (see {@link #FILTERED_WARNING}).
 */
public final class Subtotals {

    /** At most this many groupings (extra queries) per query. */
    public static final int MAX_GROUPINGS = 12;

    static final String FILTERED_WARNING = "Totals include every group that passes the filters, also groups that "
            + "the Totals conditions or Top N leave out of the rows.";

    /**
     * One grouping to run. {@code query} is null when the grouping is every dimension (the rows themselves);
     * {@code columnMap[i]} is the column of the grouping's result that holds main column {@code i}, or -1.
     */
    public record Plan(List<String> groupedBy, QueryDefinition query, int[] columnMap) {

        /** The grouping is every dimension: its rows are the main rows. */
        public boolean usesRows() {
            return query == null && columnMap != null;
        }

        /** No measure has a value at this level: nothing to run, no rows. */
        public boolean empty() {
            return query == null && columnMap == null;
        }
    }

    private Subtotals() {
    }

    /**
     * The groupings of {@code q.totals()} as queries, checked against the main query's {@code columns} (one per
     * dimension then measure). A 400 when a grouping names something that is not a dimension of the query, or when
     * there are too many groupings. Empty when no totals are asked for, or when the columns do not line up with the
     * definition (then no totals are given).
     */
    public static List<Plan> plan(QueryDefinition q, List<ResultColumn> columns) {
        Totals totals = q.totals();
        if (totals == null || totals.groupings().isEmpty()) {
            return List.of();
        }
        if (totals.groupings().size() > MAX_GROUPINGS) {
            throw bad("TOO_MANY_TOTALS", "A query can ask for at most " + MAX_GROUPINGS + " total groupings",
                    "totals.groupings");
        }
        int d = q.dimensions().size();
        if (columns.size() != d + q.measures().size()) {
            return List.of();
        }
        List<Plan> plans = new ArrayList<>();
        Set<Set<Integer>> seen = new LinkedHashSet<>();
        for (int g = 0; g < totals.groupings().size(); g++) {
            Set<Integer> grouped = new TreeSet<>();
            for (String name : totals.groupings().get(g)) {
                int index = dimensionIndex(name, columns, d);
                if (index < 0) {
                    throw bad("NOT_A_DIMENSION", "Totals: '" + shorten(name) + "' is not a dimension of the query",
                            "totals.groupings[" + g + "]");
                }
                grouped.add(index);
            }
            if (seen.add(grouped)) {
                plans.add(plan(q, columns, List.copyOf(grouped)));
            }
        }
        return plans;
    }

    private static Plan plan(QueryDefinition q, List<ResultColumn> columns, List<Integer> grouped) {
        int d = q.dimensions().size();
        List<String> names = grouped.stream().map(i -> columns.get(i).name()).toList();
        int[] map = new int[columns.size()];
        if (grouped.size() == d) {
            for (int i = 0; i < map.length; i++) {
                map[i] = i;
            }
            return new Plan(names, null, map);
        }
        List<Dimension> dims = grouped.stream().map(i -> q.dimensions().get(i)).toList();
        for (int i = 0; i < d; i++) {
            map[i] = grouped.indexOf(i);
        }
        List<Measure> measures = new ArrayList<>();
        for (int j = 0; j < q.measures().size(); j++) {
            Measure m = atLevel(q.measures().get(j), columns, d, grouped);
            int at = m == null ? -1 : measures.indexOf(m);
            if (m != null && at < 0) {
                measures.add(m);
                at = measures.size() - 1;
            }
            map[d + j] = at < 0 ? -1 : dims.size() + at;
        }
        if (measures.isEmpty()) {
            return new Plan(names, null, null);
        }
        QueryDefinition query = new QueryDefinition(q.datasetId(), dims, measures, q.filters(), List.of(), q.limit(),
                q.calculatedFields(), List.of(), null, null);
        return new Plan(names, query, map);
    }

    /** The measure as computed at a coarser level, or null when it has no value there. */
    static Measure atLevel(Measure m, List<ResultColumn> columns, int d, List<Integer> grouped) {
        Modifier mod = m.modifier();
        if (mod == null || mod.type() == null) {
            return m;
        }
        ModifierType type = mod.type();
        switch (type) {
            case RANK, DENSE_RANK -> {
                return null;
            }
            case PERCENT_OF_TOTAL -> {
                List<String> partition = mod.partitionBy().stream()
                        .filter(p -> grouped.contains(dimensionIndex(p, columns, d))).toList();
                return new Measure(m.field(), m.aggregation(), new Modifier(type, null, partition, null, null));
            }
            default -> {
                int along = along(mod.along(), columns, d);
                if (along >= 0 && grouped.contains(along)) {
                    return new Measure(m.field(), m.aggregation(), new Modifier(type, columns.get(along).name(),
                            List.of(), mod.periods(), null));
                }
                return type == ModifierType.RUNNING_TOTAL ? new Measure(m.field(), m.aggregation()) : null;
            }
        }
    }

    /** The dimension a running total or comparison runs along, chosen as the compiler does; -1 when none. */
    private static int along(String name, List<ResultColumn> columns, int d) {
        if (name != null) {
            return dimensionIndex(name, columns, d);
        }
        int temporal = -1;
        int count = 0;
        for (int i = 0; i < d; i++) {
            if (columns.get(i).dataType().temporal()) {
                temporal = i;
                count++;
            }
        }
        if (count == 1) {
            return temporal;
        }
        return d == 1 ? 0 : -1;
    }

    /** A dimension by result column name, then by field name; -1 when the query has no such dimension. */
    private static int dimensionIndex(String name, List<ResultColumn> columns, int d) {
        for (int i = 0; i < d; i++) {
            if (columns.get(i).name().equals(name)) {
                return i;
            }
        }
        for (int i = 0; i < d; i++) {
            if (name != null && name.equals(columns.get(i).field())) {
                return i;
            }
        }
        return -1;
    }

    /** A row of a grouping's result in the main result's layout. */
    static List<Object> layout(List<Object> row, int[] map) {
        List<Object> out = new ArrayList<>(map.length);
        for (int index : map) {
            out.add(index < 0 ? null : row.get(index));
        }
        return out;
    }

    /** The warning totals need when the rows are cut by HAVING or top N; null otherwise. */
    static String warning(QueryDefinition q) {
        return !q.having().isEmpty() || q.topN() != null ? FILTERED_WARNING : null;
    }

    /**
     * The totals of a matrix saved without them (by the AI or the API): every dimension but the last are rows, the
     * last one (when there are two or more) the columns, as the web app reads such a matrix. Null without
     * dimensions.
     */
    public static Totals matrixDefaults(QueryDefinition q) {
        List<String> names = q.dimensions().stream().map(Subtotals::columnName).toList();
        if (names.isEmpty()) {
            return null;
        }
        int r = names.size() >= 2 ? names.size() - 1 : names.size();
        return new Totals(matrixGroupings(names.subList(0, r), names.subList(r, names.size()), true));
    }

    /**
     * The groupings a matrix needs, most important first (cut at {@link #MAX_GROUPINGS}): the grand totals, the row
     * totals across columns, then each row level's subtotals with and without the columns. The same rule as the web
     * app's {@code matrixGroupings}.
     */
    public static List<List<String>> matrixGroupings(List<String> rows, List<String> cols, boolean grandTotal) {
        List<List<String>> out = new ArrayList<>();
        boolean pivoted = !cols.isEmpty();
        if (grandTotal) {
            out.add(List.of());
            if (pivoted) {
                out.add(List.copyOf(cols));
            }
        }
        if (pivoted) {
            out.add(List.copyOf(rows));
        }
        for (int k = 1; k < rows.size(); k++) {
            out.add(List.copyOf(rows.subList(0, k)));
            if (pivoted) {
                List<String> withCols = new ArrayList<>(rows.subList(0, k));
                withCols.addAll(cols);
                out.add(withCols);
            }
        }
        return out.size() > MAX_GROUPINGS ? List.copyOf(out.subList(0, MAX_GROUPINGS)) : out;
    }

    /** The result column name of a dimension: {@code field} or {@code field__month}. */
    static String columnName(Dimension d) {
        return d.timeGrain() == null ? d.field() : d.field() + "__" + d.timeGrain().name().toLowerCase(Locale.ROOT);
    }

    private static String shorten(String name) {
        String text = String.valueOf(name);
        return text.length() > 80 ? text.substring(0, 80) + "…" : text;
    }

    private static ApiErrorsException bad(String code, String message, String path) {
        return new ApiErrorsException(HttpStatus.BAD_REQUEST, new ApiError(code, message, path, null, null, null));
    }
}
