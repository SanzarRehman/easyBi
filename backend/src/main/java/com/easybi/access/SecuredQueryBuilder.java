package com.easybi.access;

import com.easybi.access.AccessPlanner.PlannedColumn;
import com.easybi.access.AccessPlanner.RowFilter;
import com.easybi.access.AccessPlanner.TableAccessPlan;
import com.easybi.connector.dialect.PostgresDialect;
import com.easybi.connector.dialect.SqlDialect;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Turns an access plan into SQL for one engine's {@link SqlDialect}. Identifiers come only from the catalog and are
 * always quoted; every value is a bound parameter, never part of the SQL text. Masking happens in the database, so
 * masked values never leave it. The overloads without a dialect use PostgreSQL.
 */
public final class SecuredQueryBuilder {

    private SecuredQueryBuilder() {
    }

    public record SecuredQuery(String sql, Map<String, Object> params) {
    }

    /** {@code select <visible columns> from <table> where <row filters> limit :limit} (PostgreSQL). */
    public static SecuredQuery selectRows(TableAccessPlan plan, int limit) {
        return selectRows(plan, limit, PostgresDialect.INSTANCE);
    }

    /** The visible columns of the table, row filters applied, capped at {@code limit} rows. */
    public static SecuredQuery selectRows(TableAccessPlan plan, int limit, SqlDialect dialect) {
        List<String> select = new ArrayList<>();
        for (PlannedColumn column : plan.columns()) {
            select.add(expression(column, null, dialect) + " as " + dialect.quote(column.name()));
        }
        Map<String, Object> params = new LinkedHashMap<>();
        String sql = "select "
                + (select.isEmpty() ? "null as " + dialect.quote("(no visible columns)") : String.join(", ", select))
                + " from " + relation(plan, dialect, "v")
                + " where " + whereClause(plan, null, params, dialect);
        params.put("limit", limit);
        return new SecuredQuery(dialect.limit(sql, "limit"), params);
    }

    /**
     * What a query reads for the planned table: {@code schema.table}, or for a custom SQL table its SELECT as a
     * derived table named {@code alias} (the SQL text on lines of its own, so a trailing comment ends there).
     * With a null alias a plain table gets none.
     */
    public static String relation(TableAccessPlan plan, SqlDialect dialect, String alias) {
        if (plan.virtual()) {
            return "(\n" + plan.sourceSql() + "\n) as " + dialect.quote(alias == null ? "v" : alias);
        }
        String table = dialect.table(plan.schema(), plan.table());
        return alias == null || "v".equals(alias) ? table : table + " as " + dialect.quote(alias);
    }

    /** The row restriction alone, for embedding in larger queries. Adds its parameters to {@code params}. */
    public static String whereClause(TableAccessPlan plan, Map<String, Object> params) {
        return whereClause(plan, null, params, PostgresDialect.INSTANCE);
    }

    public static String whereClause(TableAccessPlan plan, String tableAlias, Map<String, Object> params) {
        return whereClause(plan, tableAlias, params, PostgresDialect.INSTANCE);
    }

    /**
     * The row restriction with every column qualified by {@code tableAlias} (null for none), for queries that join
     * several tables. Adds its parameters to {@code params}. Row-policy values are bound as text: PostgreSQL reads
     * them as the column's own type (and uses its index); MySQL and SQL Server convert them to the column's type.
     */
    public static String whereClause(TableAccessPlan plan, String tableAlias, Map<String, Object> params,
                                     SqlDialect dialect) {
        if (plan.noRows()) {
            return dialect.falseCondition();
        }
        if (plan.rowFilters().isEmpty()) {
            return dialect.trueCondition();
        }
        List<String> conditions = new ArrayList<>();
        int index = params.size();
        for (RowFilter filter : plan.rowFilters()) {
            String name = "rls" + index++;
            conditions.add(dialect.column(tableAlias, filter.column()) + " in (:" + name + ")");
            params.put(name, filter.values());
        }
        return "(" + String.join(" and ", conditions) + ")";
    }

    static String expression(PlannedColumn column) {
        return expression(column, null, PostgresDialect.INSTANCE);
    }

    public static String expression(PlannedColumn column, String tableAlias) {
        return expression(column, tableAlias, PostgresDialect.INSTANCE);
    }

    /** The column as the user may see it (masked in the database if a policy says so), qualified by the alias. */
    public static String expression(PlannedColumn column, String tableAlias, SqlDialect dialect) {
        String c = dialect.column(tableAlias, column.name());
        if (column.action() == null) {
            return c;
        }
        return switch (column.action()) {
            case MASK_FULL -> dialect.maskFull(c);
            case MASK_LAST4 -> dialect.maskLast4(c);
            case HIDE -> throw new IllegalArgumentException("Hidden columns are never selected");
        };
    }

    /** {@code "alias"."column"}, or just {@code "column"} when the alias is null (PostgreSQL quoting). */
    public static String column(String tableAlias, String column) {
        return PostgresDialect.INSTANCE.column(tableAlias, column);
    }

    /** Postgres identifier quoting: wrap in double quotes, double any embedded double quote. */
    public static String quote(String identifier) {
        return PostgresDialect.INSTANCE.quote(identifier);
    }
}
