package com.easybi.query;

import com.easybi.connector.dialect.SqlDialect;
import com.easybi.dataset.DatasetModel.Aggregation;
import com.easybi.query.QueryDefinition.ModifierType;
import com.easybi.query.QueryDefinition.TimeGrain;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;

/**
 * Builds the statement for queries with measure modifiers, conditions on modified measures, or top N. The
 * aggregated query (with row security, filters and HAVING) becomes the first common table expression {@code q1};
 * window functions over its rows go in {@code q2}, the top N rank in {@code q3} (over the rows that pass the
 * conditions on modified measures, so a filtered-out row never takes a top N place), and the final select filters,
 * orders and caps the result. Nothing is computed in Java and no rows the user may not see ever enter {@code q1}.
 *
 * <p>When the query filters the date a comparison or moving average runs along, the earlier periods it reads were
 * filtered out of {@code q1}. Those modifiers then read look-back aggregates instead: the same aggregated query
 * (same row security, other filters and HAVING) with the date filters applied to each row's date moved forward by
 * the offset ({@code e<k>} per comparison offset; {@code m<j>}, with its window values in {@code n<j>}, per moving
 * average). They are only joined to the rows of {@code q1}, so the result never has a row outside the filter.
 *
 * <p>Column names: {@code a<i>} for the aggregated items, {@code w<j>} for window values, {@code rn} for the rank,
 * {@code c<k>} for the result columns.
 */
final class AnalyticStatement {

    /** A value of the aggregated rows: stage-1 item {@code item}, or window value {@code window}. */
    record Source(int item, int window) {
        static Source item(int item) {
            return new Source(item, -1);
        }

        static Source window(int window) {
            return new Source(-1, window);
        }

        String name() {
            return window >= 0 ? "w" + window : "a" + item;
        }
    }

    /**
     * A modifier over measure item {@code measure}: {@code along} and {@code partition} are dimension indexes;
     * {@code shiftUnit} and {@code shift} say which earlier period a comparison joins.
     */
    record Window(ModifierType type, int measure, int along, List<Integer> partition, int periods, boolean desc,
                  TimeGrain shiftUnit, int shift) {
    }

    /** {@code combine}: how a measure column folds into the Others row (SUM, MIN, MAX), or null for no value. */
    record Column(Source source, Aggregation combine) {
    }

    record Top(Source value, List<Integer> partition, boolean desc, String limitParameter, boolean others,
               String othersParameter) {
    }

    record SortKey(int column, boolean desc) {
    }

    private AnalyticStatement() {
    }

    /** The common table expressions to put before the capped final statement. */
    static String with(SqlDialect d, String aggregate, List<Window> windows, Top top, int dimensions,
                       List<String> outer) {
        return with(d, aggregate, windows, top, dimensions, outer, Map.of(), Map.of());
    }

    /**
     * As above, with look-back aggregates: {@code earlier} by comparison key ({@link #key(Window)}), {@code wide}
     * by the index of a moving-average window.
     */
    static String with(SqlDialect d, String aggregate, List<Window> windows, Top top, int dimensions,
                       List<String> outer, Map<String, String> earlier, Map<Integer, String> wide) {
        StringBuilder sql = new StringBuilder("with ").append(d.quote("q1")).append(" as (").append(aggregate)
                .append(")");
        Map<String, String> earlierNames = new LinkedHashMap<>();
        for (Map.Entry<String, String> e : earlier.entrySet()) {
            String name = "e" + earlierNames.size();
            earlierNames.put(e.getKey(), name);
            sql.append(", ").append(d.quote(name)).append(" as (").append(e.getValue()).append(")");
        }
        for (Map.Entry<Integer, String> m : wide.entrySet()) {
            Window w = windows.get(m.getKey());
            sql.append(", ").append(d.quote("m" + m.getKey())).append(" as (").append(m.getValue()).append("), ")
                    .append(d.quote("n" + m.getKey())).append(" as (select ").append(d.quote("x")).append(".*, ")
                    .append(movingAverage(d, dimensions, w)).append(" as ").append(d.quote("v")).append(" from ")
                    .append(d.quote("m" + m.getKey())).append(" as ").append(d.quote("x")).append(")");
        }
        String last = "q1";
        if (!windows.isEmpty()) {
            sql.append(", ").append(d.quote("q2")).append(" as (")
                    .append(windows(d, dimensions, windows, earlierNames, wide.keySet())).append(")");
            last = "q2";
        }
        if (top != null) {
            List<String> order = new ArrayList<>();
            order.add(order(d, col(d, top.value()), top.desc()));
            for (int i = 0; i < dimensions; i++) {
                if (!top.partition().contains(i)) {
                    order.add(order(d, col(d, Source.item(i)), false));
                }
            }
            sql.append(", ").append(d.quote("q3")).append(" as (select ").append(d.quote("x"))
                    .append(".*, row_number() over (").append(partition(d, top.partition())).append("order by ")
                    .append(String.join(", ", order)).append(") as ").append(d.quote("rn")).append(" from ")
                    .append(d.quote(last)).append(" as ").append(d.quote("x"))
                    .append(outer.isEmpty() ? "" : " where " + String.join(" and ", outer)).append(")");
        }
        return sql.append(' ').toString();
    }

    /**
     * The final select over the last stage (without the WITH clause).
     *
     * @param outer      conditions on the final rows, over {@code "x"} (modified measures, written by the compiler)
     * @param textColumn turns the first column into text, for the Others row
     */
    static String select(SqlDialect d, int dimensions, List<Column> columns, List<Window> windows, Top top,
                         List<String> outer, List<SortKey> sort, UnaryOperator<String> textColumn) {
        String last = top != null ? "q3" : windows.isEmpty() ? "q1" : "q2";
        List<String> where = new ArrayList<>(top != null ? List.of() : outer);
        if (top != null && top.others()) {
            return others(d, columns, top, where, last, sort, textColumn);
        }
        if (top != null) {
            where.add(d.column("x", "rn") + " <= :" + top.limitParameter());
        }
        List<String> select = new ArrayList<>();
        for (int i = 0; i < columns.size(); i++) {
            select.add(col(d, columns.get(i).source()) + " as " + d.quote("c" + i));
        }
        List<String> order = new ArrayList<>();
        if (!sort.isEmpty()) {
            sort.forEach(k -> order.add(order(d, col(d, columns.get(k.column()).source()), k.desc())));
        } else if (top != null) {
            top.partition().forEach(i -> order.add(order(d, col(d, Source.item(i)), false)));
            order.add(order(d, d.column("x", "rn"), false));
        } else {
            for (int i = 0; i < dimensions; i++) {
                order.add(order(d, col(d, Source.item(i)), false));
            }
        }
        return "select " + String.join(", ", select) + " from " + d.quote(last) + " as " + d.quote("x")
                + (where.isEmpty() ? "" : " where " + String.join(" and ", where))
                + (order.isEmpty() ? "" : " order by " + String.join(", ", order));
    }

    /** The top rows, then one Others row folding the rest; Others always sorts last. */
    private static String others(SqlDialect d, List<Column> columns, Top top, List<String> outer, String last,
                                 List<SortKey> sort, UnaryOperator<String> textColumn) {
        String from = " from " + d.quote(last) + " as " + d.quote("x");
        List<String> kept = new ArrayList<>(outer);
        kept.add(d.column("x", "rn") + " <= :" + top.limitParameter());
        List<String> rest = new ArrayList<>(outer);
        rest.add(d.column("x", "rn") + " > :" + top.limitParameter());
        List<String> first = new ArrayList<>();
        List<String> second = new ArrayList<>();
        for (int i = 0; i < columns.size(); i++) {
            Column c = columns.get(i);
            String alias = " as " + d.quote("c" + i);
            if (i == 0) {
                first.add(textColumn.apply(col(d, c.source())) + alias);
                second.add(d.textParameter(":" + top.othersParameter()) + alias);
                continue;
            }
            first.add(col(d, c.source()) + alias);
            second.add((c.combine() == null ? "null"
                    : c.combine().name().toLowerCase(java.util.Locale.ROOT) + "(" + col(d, c.source()) + ")") + alias);
        }
        first.add("0 as " + d.quote("o"));
        first.add(d.column("x", "rn") + " as " + d.quote("r"));
        second.add("1 as " + d.quote("o"));
        second.add("0 as " + d.quote("r"));
        String union = "select " + String.join(", ", first) + from + " where " + String.join(" and ", kept)
                + " union all select " + String.join(", ", second) + from + " where " + String.join(" and ", rest)
                + " having count(*) > 0";
        List<String> select = new ArrayList<>();
        for (int i = 0; i < columns.size(); i++) {
            select.add(d.column("u", "c" + i));
        }
        List<String> order = new ArrayList<>();
        order.add(d.column("u", "o"));
        if (sort.isEmpty()) {
            order.add(d.column("u", "r"));
        } else {
            sort.forEach(k -> order.add(order(d, d.column("u", "c" + k.column()), k.desc())));
        }
        return "select " + String.join(", ", select) + " from (" + union + ") " + d.quote("u") + " order by "
                + String.join(", ", order);
    }

    /** The key of a comparison's earlier-period join: the dimension it runs along and the offset. */
    static String key(Window w) {
        return w.along() + ":" + w.shiftUnit() + ":" + w.shift();
    }

    private static String movingAverage(SqlDialect d, int dimensions, Window w) {
        return d.avg(d.column("x", "a" + w.measure())) + " over (" + partitionExcept(d, dimensions, w.along())
                + "order by " + order(d, col(d, Source.item(w.along())), false) + " rows between "
                + (w.periods() - 1) + " preceding and current row)";
    }

    /**
     * {@code q2}: the aggregated rows with one window value per modifier, joined to earlier periods as needed (from
     * {@code q1}, or from the look-back aggregate named in {@code earlier}); a moving average in {@code wide} is read
     * from its look-back window values {@code n<j>}, matched on every dimension.
     */
    private static String windows(SqlDialect d, int dimensions, List<Window> windows, Map<String, String> earlier,
                                  java.util.Set<Integer> wide) {
        Map<String, String> joins = new LinkedHashMap<>();
        List<String> wideJoins = new ArrayList<>();
        List<String> select = new ArrayList<>();
        select.add(d.quote("x") + ".*");
        for (int j = 0; j < windows.size(); j++) {
            Window w = windows.get(j);
            String m = d.column("x", "a" + w.measure());
            String others = partitionExcept(d, dimensions, w.along());
            String along = w.along() < 0 ? null : order(d, col(d, Source.item(w.along())), false);
            String value = switch (w.type()) {
                case PERCENT_OF_TOTAL -> d.divide(m, "sum(" + m + ") over (" + partition(d, w.partition()).trim()
                        + ")");
                case RUNNING_TOTAL -> "sum(" + m + ") over (" + others + "order by " + along
                        + " rows between unbounded preceding and current row)";
                case MOVING_AVERAGE -> {
                    if (!wide.contains(j)) {
                        yield movingAverage(d, dimensions, w);
                    }
                    String alias = "pm" + j;
                    List<String> on = new ArrayList<>();
                    for (int i = 0; i < dimensions; i++) {
                        on.add(d.nullSafeEquals(d.column(alias, "a" + i), d.column("x", "a" + i)));
                    }
                    wideJoins.add(" left join " + d.quote("n" + j) + " as " + d.quote(alias) + " on "
                            + String.join(" and ", on));
                    yield d.column(alias, "v");
                }
                case RANK, DENSE_RANK -> w.type().name().toLowerCase(java.util.Locale.ROOT) + "() over ("
                        + partition(d, w.partition()) + "order by " + order(d, m, w.desc()) + ")";
                default -> {
                    String alias = joins.computeIfAbsent(key(w), k -> "p" + joins.size());
                    String previous = d.column(alias, "a" + w.measure());
                    yield switch (w.type()) {
                        case PREVIOUS_PERIOD_VALUE, LAST_YEAR_VALUE -> previous;
                        case PREVIOUS_PERIOD_DIFFERENCE, LAST_YEAR_DIFFERENCE -> "(" + m + " - " + previous + ")";
                        default -> d.divide("(" + m + " - " + previous + ")", previous);
                    };
                }
            };
            select.add(value + " as " + d.quote("w" + j));
        }
        StringBuilder sql = new StringBuilder("select ").append(String.join(", ", select)).append(" from ")
                .append(d.quote("q1")).append(" as ").append(d.quote("x"));
        for (Map.Entry<String, String> join : joins.entrySet()) {
            String[] key = join.getKey().split(":");
            int along = Integer.parseInt(key[0]);
            TimeGrain unit = TimeGrain.valueOf(key[1]);
            int shift = Integer.parseInt(key[2]);
            String p = join.getValue();
            List<String> on = new ArrayList<>();
            on.add(d.column(p, "a" + along) + " = " + d.addPeriods(unit, d.column("x", "a" + along), -shift));
            for (int i = 0; i < dimensions; i++) {
                if (i != along) {
                    on.add(d.nullSafeEquals(d.column(p, "a" + i), d.column("x", "a" + i)));
                }
            }
            sql.append(" left join ").append(d.quote(earlier.getOrDefault(join.getKey(), "q1"))).append(" as ")
                    .append(d.quote(p)).append(" on ").append(String.join(" and ", on));
        }
        wideJoins.forEach(sql::append);
        return sql.toString();
    }

    private static String partitionExcept(SqlDialect d, int dimensions, int along) {
        List<Integer> others = new ArrayList<>();
        for (int i = 0; i < dimensions; i++) {
            if (i != along) {
                others.add(i);
            }
        }
        return partition(d, others);
    }

    /** {@code partition by x.a1, x.a2 } (with a trailing space), or empty. */
    private static String partition(SqlDialect d, List<Integer> dimensions) {
        if (dimensions.isEmpty()) {
            return "";
        }
        return "partition by " + String.join(", ", dimensions.stream().map(i -> col(d, Source.item(i))).toList())
                + " ";
    }

    private static String col(SqlDialect d, Source source) {
        return d.column("x", source.name());
    }

    /** One ORDER BY key with empty values last, in either direction, on every engine. */
    static String order(SqlDialect d, String expression, boolean desc) {
        String direction = desc ? " desc" : " asc";
        return d.supportsNullsLast() ? expression + direction + " nulls last"
                : "case when " + expression + " is null then 1 else 0 end, " + expression + direction;
    }
}
