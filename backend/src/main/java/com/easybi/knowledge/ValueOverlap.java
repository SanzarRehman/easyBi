package com.easybi.knowledge;

import com.easybi.connection.SourceHandle;
import com.easybi.connector.dialect.SqlDialect;
import com.easybi.dataset.DatasetModel.DataKind;
import com.easybi.graph.relationship.RelationshipDiscovery;
import java.util.Locale;
import java.util.Set;

/**
 * How many values of a referencing column are found in the column it would join to: the data's own evidence for a
 * join. Reads a bounded sample of distinct values through the connection's read-only pool and returns only counts.
 */
final class ValueOverlap {

    /** Fewer distinct values than this say nothing either way. */
    static final int MIN_CHECKED = 5;

    private static final Set<String> TEXT_TYPES = Set.of("character varying", "varchar", "text", "character", "char",
            "bpchar", "nvarchar", "nchar", "ntext", "citext", "name", "tinytext", "mediumtext", "longtext");

    private ValueOverlap() {
    }

    /** {@code checked}: distinct non-null values of the referencing column read; {@code matched}: found. */
    record Overlap(int checked, int matched) {

        double ratio() {
            return checked == 0 ? 0 : matched / (double) checked;
        }

        boolean telling() {
            return checked >= MIN_CHECKED;
        }
    }

    /**
     * Whether values of the two types can be compared with {@code =} on every engine without a cast: numbers with
     * numbers, character strings with character strings, and otherwise only the same type.
     */
    static boolean comparable(String sourceType, String targetType) {
        if (sourceType == null || targetType == null) {
            return false;
        }
        DataKind a = DataKind.of(sourceType);
        DataKind b = DataKind.of(targetType);
        if (a != b || a == DataKind.BOOLEAN) {
            return false;
        }
        if (a == DataKind.NUMBER) {
            return true;
        }
        String x = base(sourceType);
        String y = base(targetType);
        return x.equals(y) || (TEXT_TYPES.contains(x) && TEXT_TYPES.contains(y));
    }

    static String base(String type) {
        String t = type.toLowerCase(Locale.ROOT).trim();
        int paren = t.indexOf('(');
        return (paren < 0 ? t : t.substring(0, paren)).trim();
    }

    /**
     * The confidence of a suggested join after its value check: raised when nearly every value is found, lowered
     * when most are not; unchanged when too few values were read. Never 1 (only declared and typed joins are).
     */
    static double adjust(double confidence, Overlap overlap) {
        return overlap == null ? confidence
                : RelationshipDiscovery.valueAdjusted(confidence, overlap.checked(), overlap.ratio());
    }

    /**
     * The check statement: distinct values among the first {@code scanRows} non-null values of the source column (at
     * most {@code sampleValues}), and how many of them exist in the target column.
     */
    static String sql(SqlDialect d, String sourceSchema, String sourceTable, String sourceColumn, String targetSchema,
                      String targetTable, String targetColumn) {
        String sc = d.quote(sourceColumn);
        String rows = d.limit("select " + sc + " as v from " + d.table(sourceSchema, sourceTable) + " where " + sc
                + " is not null", "scanRows");
        String sample = d.limit("select v from (" + rows + ") x group by v", "sampleValues");
        return "select count(*) as checked, coalesce(sum(case when exists (select 1 from "
                + d.table(targetSchema, targetTable) + " t where t." + d.quote(targetColumn)
                + " = s.v) then 1 else 0 end), 0) as matched from (" + sample + ") s";
    }

    static Overlap measure(SourceHandle source, String sourceSchema, String sourceTable, String sourceColumn,
                           String targetSchema, String targetTable, String targetColumn, int sampleValues,
                           int timeoutSeconds) {
        String sql = sql(source.dialect(), sourceSchema, sourceTable, sourceColumn, targetSchema, targetTable,
                targetColumn);
        return source.jdbc().sql(sql).param("scanRows", Math.min(sampleValues * 20, 1_000_000))
                .param("sampleValues", sampleValues).withQueryTimeout(timeoutSeconds)
                .query((rs, i) -> new Overlap(rs.getInt("checked"), rs.getInt("matched"))).single();
    }
}
