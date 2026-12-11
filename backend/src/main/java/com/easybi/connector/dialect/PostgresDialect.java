package com.easybi.connector.dialect;

import com.easybi.dataset.DatasetModel.DataKind;
import com.easybi.query.QueryDefinition.TimeGrain;
import java.time.LocalDate;
import java.util.Locale;

/**
 * PostgreSQL (live sources and EasyBi's managed data store). Parameters are sent untyped
 * ({@code stringtype=unspecified}), so Postgres reads text values as the compared column's type and keeps using its
 * indexes.
 */
public final class PostgresDialect implements SqlDialect {

    public static final PostgresDialect INSTANCE = new PostgresDialect();

    private PostgresDialect() {
    }

    @Override
    public String name() {
        return "PostgreSQL";
    }

    @Override
    public String quote(String identifier) {
        SqlDialect.checkIdentifier(identifier);
        return '"' + identifier.replace("\"", "\"\"") + '"';
    }

    @Override
    public String trueCondition() {
        return "true";
    }

    @Override
    public String falseCondition() {
        return "false";
    }

    @Override
    public String castToText(String expression) {
        return "cast(" + expression + " as text)";
    }

    @Override
    public String maskFull(String c) {
        return "case when " + c + " is null then null else '••••' end";
    }

    @Override
    public String maskLast4(String c) {
        return "case when " + c + " is null then null"
                + " when length(" + c + "::text) <= 4 then repeat('•', length(" + c + "::text))"
                + " else repeat('•', length(" + c + "::text) - 4) || right(" + c + "::text, 4) end";
    }

    @Override
    public String timeGrain(TimeGrain grain, String expression) {
        return "cast(date_trunc('" + grain.name().toLowerCase(Locale.ROOT) + "', " + expression + ") as date)";
    }

    @Override
    public String distinctFrom(String expression, String parameter) {
        return expression + " is distinct from " + parameter;
    }

    @Override
    public String likeInsensitive(String expression, String parameter) {
        return castToText(expression) + " ilike " + parameter + " escape '\\'";
    }

    @Override
    public String escapeLike(String value) {
        return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    @Override
    public String limit(String select, String parameter) {
        return select + " limit :" + parameter;
    }

    @Override
    public boolean supportsNullsLast() {
        return true;
    }

    @Override
    public boolean supportsPositionalGroupBy() {
        return true;
    }

    @Override
    public Object bind(String text, DataKind kind) {
        return text;
    }

    @Override
    public Object bindDate(LocalDate date) {
        return date.toString();
    }
}
