package com.easybi.virtualtable;

import com.easybi.access.AccessPlanner.PlannedColumn;
import com.easybi.access.AccessPlanner.RowFilter;
import com.easybi.access.AccessPlanner.TableAccessPlan;
import com.easybi.access.AccessPolicyService.ColumnAction;
import com.easybi.access.SecuredQueryBuilder;
import com.easybi.common.ApiErrorsException;
import com.easybi.connector.dialect.MySqlDialect;
import com.easybi.connector.dialect.PostgresDialect;
import com.easybi.connector.dialect.SqlServerDialect;
import java.sql.ResultSetMetaData;
import java.sql.Types;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The SQL text custom SQL tables become on each engine, and how their columns are typed. */
class CustomSqlTextTest {

    private static final String SQL = "select id, region from sales.account -- note";

    private static TableAccessPlan plan(String sql) {
        return new TableAccessPlan(7, "easybi_virtual", "accounts",
                List.of(new PlannedColumn("id", "integer", null),
                        new PlannedColumn("region", "text", ColumnAction.MASK_FULL)),
                List.of(), List.of(new RowFilter("region", "region", List.of("NORTH"))), false, null, sql);
    }

    @Test
    void probesReadNoRowsOnEveryEngine() {
        assertThat(ColumnDiscovery.probe(SQL, PostgresDialect.INSTANCE))
                .isEqualTo("select * from (\n" + SQL + "\n) as \"v\" limit 0");
        assertThat(ColumnDiscovery.probe(SQL, MySqlDialect.INSTANCE))
                .isEqualTo("select * from (\n" + SQL + "\n) as `v` limit 0");
        assertThat(ColumnDiscovery.probe(SQL, SqlServerDialect.INSTANCE))
                .isEqualTo("select top (0) * from (\n" + SQL + "\n) as [v]");
    }

    @Test
    void customSqlIsADerivedTableWithSecurityOnTop() {
        assertThat(SecuredQueryBuilder.relation(plan(SQL), SqlServerDialect.INSTANCE, "t0"))
                .isEqualTo("(\n" + SQL + "\n) as [t0]");
        assertThat(SecuredQueryBuilder.relation(plan(null), PostgresDialect.INSTANCE, "t0"))
                .isEqualTo("\"easybi_virtual\".\"accounts\" as \"t0\"");
        assertThat(SecuredQueryBuilder.relation(plan(null), PostgresDialect.INSTANCE, null))
                .isEqualTo("\"easybi_virtual\".\"accounts\"");

        String preview = SecuredQueryBuilder.selectRows(plan(SQL), 10, SqlServerDialect.INSTANCE).sql();
        assertThat(preview).contains("(\n" + SQL + "\n) as [v]").contains("[region] in (")
                .doesNotContain("[easybi_virtual]");
        String mysql = SecuredQueryBuilder.selectRows(plan(SQL), 10, MySqlDialect.INSTANCE).sql();
        assertThat(mysql).contains("(\n" + SQL + "\n) as `v`").contains("limit");
    }

    @Test
    void columnTypesMapToCatalogTypes() {
        assertThat(ColumnDiscovery.typeName(Types.BIT, "bool")).isEqualTo("boolean");
        assertThat(ColumnDiscovery.typeName(Types.BIT, "bit")).isEqualTo("boolean");
        assertThat(ColumnDiscovery.typeName(Types.BIT, "varbit")).isEqualTo("text");
        assertThat(ColumnDiscovery.typeName(Types.BOOLEAN, "boolean")).isEqualTo("boolean");
        assertThat(ColumnDiscovery.typeName(Types.TINYINT, "tinyint")).isEqualTo("smallint");
        assertThat(ColumnDiscovery.typeName(Types.INTEGER, "int4")).isEqualTo("integer");
        assertThat(ColumnDiscovery.typeName(Types.BIGINT, "int8")).isEqualTo("bigint");
        assertThat(ColumnDiscovery.typeName(Types.DECIMAL, "decimal")).isEqualTo("numeric");
        assertThat(ColumnDiscovery.typeName(Types.FLOAT, "float")).isEqualTo("double");
        assertThat(ColumnDiscovery.typeName(Types.DATE, "date")).isEqualTo("date");
        assertThat(ColumnDiscovery.typeName(Types.TIMESTAMP_WITH_TIMEZONE, "timestamptz")).isEqualTo("timestamp");
        assertThat(ColumnDiscovery.typeName(Types.TIME, "time")).isEqualTo("time");
        assertThat(ColumnDiscovery.typeName(Types.VARCHAR, "NVARCHAR")).isEqualTo("nvarchar");
        assertThat(ColumnDiscovery.typeName(Types.OTHER, null)).isEqualTo("text");
    }

    @Test
    void columnsNeedUsableUniqueNames() throws Exception {
        assertThat(ColumnDiscovery.columns(meta("id", "Name"))).extracting(VirtualTableApi.Column::name)
                .containsExactly("id", "Name");
        assertThatThrownBy(() -> ColumnDiscovery.columns(meta("id", "ID"))).isInstanceOf(ApiErrorsException.class)
                .hasMessageContaining("different names");
        assertThatThrownBy(() -> ColumnDiscovery.columns(meta("?column?"))).isInstanceOf(ApiErrorsException.class)
                .hasMessageContaining("no usable name");
        assertThatThrownBy(() -> ColumnDiscovery.columns(meta(" "))).isInstanceOf(ApiErrorsException.class);
        ResultSetMetaData wide = mock(ResultSetMetaData.class);
        when(wide.getColumnCount()).thenReturn(ColumnDiscovery.MAX_COLUMNS + 1);
        assertThatThrownBy(() -> ColumnDiscovery.columns(wide)).isInstanceOf(ApiErrorsException.class)
                .hasMessageContaining("more than");
    }

    private static ResultSetMetaData meta(String... names) throws Exception {
        ResultSetMetaData meta = mock(ResultSetMetaData.class);
        when(meta.getColumnCount()).thenReturn(names.length);
        for (int i = 0; i < names.length; i++) {
            when(meta.getColumnLabel(i + 1)).thenReturn(names[i]);
            when(meta.getColumnType(i + 1)).thenReturn(Types.INTEGER);
            when(meta.getColumnTypeName(i + 1)).thenReturn("int4");
            when(meta.isNullable(i + 1)).thenReturn(ResultSetMetaData.columnNullable);
        }
        return meta;
    }
}
