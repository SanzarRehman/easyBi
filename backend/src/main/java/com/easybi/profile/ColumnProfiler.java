package com.easybi.profile;

import com.easybi.connection.SourceHandle;
import com.easybi.connector.dialect.SqlDialect;
import com.easybi.dataset.CatalogLookup.ColumnInfo;
import com.easybi.dataset.DatasetModel.DataKind;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * Profiles one table from a bounded sample (PROF-01): the first {@code sample-rows} rows (a LIMIT/TOP sample, the
 * same on every engine), at most {@code max-columns} columns, every statement with the profiling timeout. Per column:
 * null count and percentage, distinct count in the sample and an estimate for the table, min/max for numbers and
 * dates, and the most frequent values of low-cardinality text columns. Min/max and top values are never computed for
 * columns under a HIDE or MASK column policy. SQL is built only through the connection's dialect from catalog names.
 */
@Component
public class ColumnProfiler {

    private static final Set<String> NO_EQUALITY = Set.of("json", "xml", "bytea", "blob", "tinyblob", "mediumblob",
            "longblob", "binary", "varbinary", "image", "geometry", "geography", "hierarchyid", "sql_variant",
            "tsvector", "tsquery", "point", "line", "lseg", "box", "path", "polygon", "circle", "ntext",
            // Oracle large objects and Snowflake semi-structured values cannot be compared or grouped.
            "clob", "nclob", "long", "bfile", "variant", "object", "array");

    private final ProfileProperties properties;

    public ColumnProfiler(ProfileProperties properties) {
        this.properties = properties;
    }

    /** Notes on a column profile: why something is missing. */
    public enum Note { POLICY, HIGH_CARDINALITY, UNSUPPORTED_TYPE, NOT_ORDERABLE }

    public record TopValue(String value, long count) {
    }

    public record ColumnResult(String column, String dataType, long nullCount, double nullPct, Long distinctCount,
                               Long distinctEstimate, String min, String max, List<TopValue> topValues,
                               List<Note> notes) {
    }

    public record TableResult(long sampleRows, boolean sampled, int columnsTotal, List<ColumnResult> columns) {
    }

    public TableResult profile(SourceHandle source, String schema, String table, List<ColumnInfo> allColumns,
                               Long rowEstimate, Set<String> policyColumns) {
        SqlDialect d = source.dialect();
        List<ColumnInfo> columns = allColumns.stream().limit(properties.maxColumns()).toList();
        StringBuilder sample = new StringBuilder("select ");
        for (int i = 0; i < columns.size(); i++) {
            sample.append(i == 0 ? "" : ", ").append(d.quote(columns.get(i).name())).append(" as c").append(i);
        }
        sample.append(" from ").append(d.table(schema, table));
        String sampleSql = d.limit(sample.toString(), "sampleRows");

        StringBuilder agg = new StringBuilder("select count(*) as n");
        for (int i = 0; i < columns.size(); i++) {
            ColumnInfo c = columns.get(i);
            agg.append(", count(c").append(i).append(") as nn").append(i);
            if (equality(source, c.dataType())) {
                agg.append(", count(distinct c").append(i).append(") as d").append(i);
            }
            if (orderable(c.dataType()) && !policyColumns.contains(c.name())) {
                agg.append(", min(c").append(i).append(") as mn").append(i);
                agg.append(", max(c").append(i).append(") as mx").append(i);
            }
        }
        agg.append(" from (").append(sampleSql).append(") s");
        Map<String, Object> row = source.jdbc().sql(agg.toString()).param("sampleRows", properties.sampleRows())
                .withQueryTimeout(properties.statementTimeoutSeconds())
                .query((ResultSet rs, int n) -> readRow(rs)).single();
        long n = ((Number) row.get("n")).longValue();
        boolean sampled = n >= properties.sampleRows();
        List<ColumnResult> results = new ArrayList<>();
        for (int i = 0; i < columns.size(); i++) {
            ColumnInfo c = columns.get(i);
            List<Note> notes = new ArrayList<>();
            long nonNull = ((Number) row.get("nn" + i)).longValue();
            Long distinct = row.get("d" + i) == null ? null : ((Number) row.get("d" + i)).longValue();
            if (distinct == null) {
                notes.add(Note.UNSUPPORTED_TYPE);
            }
            boolean covered = policyColumns.contains(c.name());
            if (covered) {
                notes.add(Note.POLICY);
            } else if (!orderable(c.dataType())) {
                notes.add(Note.NOT_ORDERABLE);
            }
            List<TopValue> top = null;
            boolean text = DataKind.of(c.dataType()) == DataKind.TEXT;
            if (text && !covered && distinct != null && distinct > 0) {
                if (distinct <= properties.lowCardinalityMax()) {
                    top = topValues(source, sampleSql, i);
                } else {
                    notes.add(Note.HIGH_CARDINALITY);
                }
            }
            results.add(new ColumnResult(c.name(), c.dataType(), n - nonNull,
                    n == 0 ? 0 : Math.round((n - nonNull) * 100_000.0 / n) / 1000.0, distinct,
                    estimate(distinct, nonNull, sampled, rowEstimate), cut(row.get("mn" + i)), cut(row.get("mx" + i)),
                    top, notes));
        }
        return new TableResult(n, sampled, allColumns.size(), results);
    }

    private List<TopValue> topValues(SourceHandle source, String sampleSql, int index) {
        String c = "c" + index;
        String sql = source.dialect().limit("select " + c + " as v, count(*) as cnt from (" + sampleSql
                + ") s where " + c + " is not null group by " + c + " order by count(*) desc, " + c, "topValues");
        return source.jdbc().sql(sql).param("sampleRows", properties.sampleRows())
                .param("topValues", properties.topValues())
                .withQueryTimeout(properties.statementTimeoutSeconds())
                .query((rs, i) -> new TopValue(cut(rs.getObject("v")), rs.getLong("cnt"))).list();
    }

    /** Distinct values in the whole table: the sample's count, scaled up when the column looks unique-ish. */
    static Long estimate(Long distinct, long nonNull, boolean sampled, Long rowEstimate) {
        if (distinct == null) {
            return null;
        }
        if (!sampled || rowEstimate == null || nonNull == 0 || rowEstimate <= nonNull) {
            return distinct;
        }
        double ratio = distinct / (double) nonNull;
        return ratio > 0.5 ? Math.round(ratio * rowEstimate) : distinct;
    }

    private String cut(Object value) {
        if (value == null) {
            return null;
        }
        String s = value.toString();
        return s.length() <= properties.maxValueLength() ? s : s.substring(0, properties.maxValueLength()) + "…";
    }

    private static Map<String, Object> readRow(ResultSet rs) throws SQLException {
        Map<String, Object> row = new LinkedHashMap<>();
        for (int i = 1; i <= rs.getMetaData().getColumnCount(); i++) {
            row.put(rs.getMetaData().getColumnLabel(i).toLowerCase(Locale.ROOT), rs.getObject(i));
        }
        return row;
    }

    static boolean orderable(String dataType) {
        DataKind kind = DataKind.of(dataType);
        return kind == DataKind.NUMBER || kind.temporal();
    }

    static boolean equality(SourceHandle source, String dataType) {
        String t = dataType == null ? "" : dataType.toLowerCase(Locale.ROOT).trim();
        String base = t.split("[ (]", 2)[0];
        if (t.endsWith("[]") || NO_EQUALITY.contains(base) || base.startsWith("json")) {
            return false;
        }
        return !("SQLSERVER".equals(source.type()) && base.equals("text"));
    }
}
