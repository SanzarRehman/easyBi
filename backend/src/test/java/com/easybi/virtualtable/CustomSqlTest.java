package com.easybi.virtualtable;

import com.easybi.common.ApiErrorsException;
import com.easybi.connector.dialect.MySqlDialect;
import com.easybi.connector.dialect.PostgresDialect;
import com.easybi.connector.dialect.SqlDialect;
import com.easybi.connector.dialect.SqlServerDialect;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CustomSqlTest {

    private static final SqlDialect PG = PostgresDialect.INSTANCE;

    private static String code(String sql, SqlDialect dialect) {
        try {
            CustomSql.check(sql, dialect);
            return "OK";
        } catch (ApiErrorsException e) {
            assertThat(e.errors().getFirst().path()).isEqualTo("sql");
            return e.errors().getFirst().code();
        }
    }

    @Test
    void readOnlySelectsWithCtesSubqueriesAndWindowsPass() {
        CustomSql.Checked checked = CustomSql.check("""
                with recent as (select id, region, amount from sales.orders where amount > 0)
                select r.region, sum(r.amount) over (partition by r.region) as total,
                       (select count(*) from sales.customer c where c.region = r.region) as customers,
                       'a;b -- not a comment' as text, amount::numeric(10, 2) as cast_amount
                from recent r -- trailing comment
                ;""", PG);
        assertThat(checked.sql()).endsWith("-- trailing comment").doesNotEndWith(";");
        assertThat(checked.runnable()).as("comments are blanked out of what runs, strings kept")
                .doesNotContain("trailing comment").contains("'a;b -- not a comment'").endsWith("from recent r");
        CustomSql.Checked hash = CustomSql.check("# the customer's orders\nselect o.id /* it's */ from shop.orders o",
                MySqlDialect.INSTANCE);
        assertThat(hash.runnable()).isEqualTo("                       \nselect o.id            from shop.orders o");
        assertThat(checked.tables()).contains("sales.orders", "sales.customer").doesNotContain("recent");
        assertThat(code("select $$it is; delete$$ as t, \"Update\" from x", PG)).isEqualTo("OK");
        assertThat(code("select $$it's$$ as t from x", PG)).isEqualTo("UNSUPPORTED_QUOTING");
        assertThat(code("select `order`, 'it''s' from shop.orders", MySqlDialect.INSTANCE)).isEqualTo("OK");
        assertThat(code("select 'it\\'s' from shop.orders", MySqlDialect.INSTANCE)).isEqualTo("UNSUPPORTED_QUOTING");
        assertThat(code("select top 10 [Order Id] from dbo.orders order by 1", SqlServerDialect.INSTANCE))
                .isEqualTo("OK");
        assertThat(code("select replace(name, 'a', 'b') as n from x", PG)).as("replace() is a function")
                .isEqualTo("OK");
    }

    @Test
    void unicodeEscapesAndControlCharactersAreRejected() {
        // U&"pg_read\005ffile" is pg_read_file to PostgreSQL, but not to a check reading names as written.
        assertThat(code("select U&\"pg_read\\005ffile\"('/etc/passwd') as x", PG)).isEqualTo("UNICODE_ESCAPE");
        assertThat(code("select u&'\\0061' as x from t", PG)).isEqualTo("UNICODE_ESCAPE");
        assertThat(code("select a & b as x from t", PG)).as("a bitwise AND is fine").isEqualTo("OK");
        assertThat(code("select \"u\" & 1 as x from t", PG)).isEqualTo("OK");
        // MySQL reads '--' followed by any control character as a comment; the check would not.
        assertThat(code("select 1 --\u0001'\n, load_file('/etc/passwd') f --\u0001'", MySqlDialect.INSTANCE))
                .isEqualTo("INVALID_SQL");
        assertThat(code("select 1 as x\tfrom t\r\n", PG)).as("tabs and line breaks are fine").isEqualTo("OK");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "''|EMPTY_SQL",
            "' ;; '|EMPTY_SQL",
            "delete from orders|NOT_A_SELECT",
            "update orders set amount = 0|NOT_A_SELECT",
            "drop table orders|NOT_A_SELECT",
            "select 1; select 2|MULTIPLE_STATEMENTS",
            "select 1; drop table x|MULTIPLE_STATEMENTS",
            "select * into backup from orders|SELECT_INTO",
            "select * from orders for update|LOCKING_CLAUSE",
            "select * from orders for share|LOCKING_CLAUSE",
            "with d as (delete from orders returning *) select * from d|NOT_A_SELECT",
            "select pg_sleep(10)|FORBIDDEN_FUNCTION",
            "select pg_catalog.pg_terminate_backend(1)|FORBIDDEN_FUNCTION",
            "select \"pg_sleep\"(1)|FORBIDDEN_FUNCTION",
            "select nextval('s')|FORBIDDEN_FUNCTION",
            "select * from dblink('x', 'y') as t(a int)|FORBIDDEN_FUNCTION",
            "select query_to_xml('delete from x', true, true, '')|FORBIDDEN_FUNCTION",
            "select * from orders where id = ?|PARAMETERS_NOT_ALLOWED",
            "select * from orders where id = :id|PARAMETERS_NOT_ALLOWED",
            "select 'open|INVALID_SQL",
            "select 1 /* open|INVALID_SQL",
            "select from where|PARSE_ERROR",
            "explain select 1|NOT_A_SELECT",
    })
    void unsafeOrInvalidPostgresSqlIsRefused(String sql, String expected) {
        assertThat(code(sql, PG)).isEqualTo(expected);
    }

    @Test
    void engineSpecificRules() {
        SqlDialect mysql = MySqlDialect.INSTANCE;
        SqlDialect mssql = SqlServerDialect.INSTANCE;
        assertThat(code("select sleep(5)", mysql)).isEqualTo("FORBIDDEN_FUNCTION");
        assertThat(code("select /*! 1; drop table x */ 1", mysql)).isEqualTo("EXECUTABLE_COMMENT");
        assertThat(code("select * from t lock in share mode", mysql)).isEqualTo("LOCKING_CLAUSE");
        assertThat(code("select * from t # comment ; drop", mysql)).isEqualTo("OK");
        assertThat(code("select 'a\\' as x; drop table t -- '", mysql))
                .as("either reading of the backslash that reveals a statement rejects the text")
                .isEqualTo("MULTIPLE_STATEMENTS");
        assertThat(code("select * from openrowset('SQLNCLI', 'x', 'select 1') as r", mssql))
                .isEqualTo("FORBIDDEN_FUNCTION");
        assertThat(code("select * from t with (updlock)", mssql)).isEqualTo("LOCKING_CLAUSE");
        assertThat(code("with c as (select 1 as a) select a from c", mssql)).isEqualTo("UNSUPPORTED_BY_ENGINE");
        assertThat(code("select a from t order by a", mssql)).isEqualTo("UNSUPPORTED_BY_ENGINE");
        assertThat(code("select a from t order by a offset 0 rows fetch next 5 rows only", mssql))
                .isEqualTo("OK");
        assertThat(code("exec sp_who", mssql)).isEqualTo("NOT_A_SELECT");
    }

    @Test
    void limitsAndPositions() {
        assertThat(code("select '" + "x".repeat(CustomSql.MAX_LENGTH) + "'", PG)).isEqualTo("SQL_TOO_LONG");
        assertThat(code("select 1\0", PG)).isEqualTo("INVALID_SQL");
        assertThatThrownBy(() -> CustomSql.check("select 1 from t where x = 1 for update", PG))
                .isInstanceOfSatisfying(ApiErrorsException.class, e ->
                        assertThat(e.errors().getFirst().position()).isEqualTo(28));
        assertThat(code(null, PG)).isEqualTo("EMPTY_SQL");
    }
}
