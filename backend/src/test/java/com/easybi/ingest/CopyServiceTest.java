package com.easybi.ingest;

import com.easybi.access.AccessPolicyService.ColumnAction;
import com.easybi.common.ApiException;
import com.easybi.connector.dialect.MySqlDialect;
import com.easybi.connector.dialect.PostgresDialect;
import com.easybi.connector.dialect.SqlServerDialect;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** How import mode reads a source table: the SQL, the row limit, the size cap and the value conversions. */
class CopyServiceTest {

    private static final CopyService.Source SOURCE = new CopyService.Source(1, "live/shop/orders", "shop", "orders",
            List.of("Order Id", "note"), List.of("int", "varchar(20)"));
    private static final List<ColumnSpec> COLUMNS = List.of(
            new ColumnSpec("Order Id", "order_id", ColumnType.INTEGER, null),
            new ColumnSpec("note", "note", ColumnType.TEXT, null));

    private static CopyService service(CopyProperties properties) {
        return new CopyService(null, null, null, null, null, null, null, null, null, null, null, properties,
                new IngestProperties(null, null, null, null));
    }

    @Test
    void sourceReadsSelectTheColumnsByNameWithALimit() {
        assertThat(CopyService.select(PostgresDialect.INSTANCE, SOURCE, COLUMNS, 11))
                .isEqualTo("select \"Order Id\", \"note\" from \"shop\".\"orders\" limit 11");
        assertThat(CopyService.select(MySqlDialect.INSTANCE, SOURCE, COLUMNS, 3))
                .isEqualTo("select `Order Id`, `note` from `shop`.`orders` limit 3");
        assertThat(CopyService.select(SqlServerDialect.INSTANCE, SOURCE, COLUMNS, 3))
                .isEqualTo("select top (3) [Order Id], [note] from [shop].[orders]");
    }

    @Test
    void readsStopAtTheRowLimitAndRespectTheSizeCap() throws Exception {
        CopyService service = service(new CopyProperties(null, null, null, 50, 7));
        ResultSet rs = rows(5);
        PreparedStatement st = statement(rs);
        Connection c = mock(Connection.class);
        when(c.prepareStatement(anyString(), anyInt(), anyInt())).thenReturn(st);
        CopyService.Stats stats = new CopyService.Stats();
        List<List<String>> written = new ArrayList<>();
        service.readRows(c, MySqlDialect.INSTANCE, SOURCE, COLUMNS, 3, 1_000, stats, written::add);
        assertThat(written).containsExactly(List.of("1", "row 1"), List.of("2", "row 2"), List.of("3", "row 3"));
        assertThat(stats.truncated).isTrue();
        assertThat(stats.bytes).isEqualTo(3 * (2 + 6));
        verify(st).setFetchSize(Integer.MIN_VALUE);
        verify(st).setQueryTimeout(7);
        verify(st).setMaxRows(4);

        PreparedStatement pgStatement = statement(rows(2));
        when(c.prepareStatement(anyString(), anyInt(), anyInt())).thenReturn(pgStatement);
        CopyService.Stats all = new CopyService.Stats();
        service.readRows(c, PostgresDialect.INSTANCE, SOURCE, COLUMNS, 3, 1_000, all, values -> { });
        assertThat(all.truncated).isFalse();
        verify(pgStatement).setFetchSize(50);

        PreparedStatement big = statement(rows(5));
        when(c.prepareStatement(anyString(), anyInt(), anyInt())).thenReturn(big);
        assertThatThrownBy(() -> service.readRows(c, PostgresDialect.INSTANCE, SOURCE, COLUMNS, 5, 20,
                new CopyService.Stats(), values -> { })).isInstanceOf(ApiException.class)
                .hasMessageContaining("max-total-mb");
    }

    @Test
    void valuesBecomeCopyText() throws Exception {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getBigDecimal(1)).thenReturn(new BigDecimal("12.50"));
        when(rs.getDouble(2)).thenReturn(Double.NaN);
        when(rs.getDouble(3)).thenReturn(1.5);
        when(rs.getBoolean(4)).thenReturn(true);
        when(rs.getObject(5, LocalDate.class)).thenReturn(LocalDate.of(2024, 1, 15));
        when(rs.getObject(6, OffsetDateTime.class)).thenReturn(OffsetDateTime.of(2024, 1, 15, 12, 0, 0, 0,
                ZoneOffset.ofHours(2)));
        when(rs.getObject(7, LocalDateTime.class)).thenReturn(LocalDateTime.of(2024, 1, 15, 8, 30));
        when(rs.getString(8)).thenReturn("text");
        assertThat(CopyService.value(rs, 1, ColumnType.NUMBER, "numeric(10,2)")).isEqualTo("12.50");
        assertThat(CopyService.value(rs, 2, ColumnType.NUMBER, "double precision")).isNull();
        assertThat(CopyService.value(rs, 3, ColumnType.NUMBER, "float")).isEqualTo("1.5");
        assertThat(CopyService.value(rs, 4, ColumnType.BOOLEAN, "boolean")).isEqualTo("true");
        assertThat(CopyService.value(rs, 5, ColumnType.DATE, "date")).isEqualTo("2024-01-15");
        assertThat(CopyService.value(rs, 6, ColumnType.TIMESTAMP, "timestamp with time zone"))
                .isEqualTo("2024-01-15T10:00");
        assertThat(CopyService.value(rs, 7, ColumnType.TIMESTAMP, "datetime")).isEqualTo("2024-01-15T08:30");
        assertThat(CopyService.value(rs, 8, ColumnType.TEXT, "text")).isEqualTo("text");
        assertThat(CopyService.value(rs, 9, ColumnType.INTEGER, "int")).isNull();
        assertThat(CopyService.value(rs, 9, ColumnType.DATE, "date")).isNull();
        assertThat(CopyService.value(rs, 9, ColumnType.TIMESTAMP, "datetimeoffset")).isNull();
        assertThat(CopyService.value(rs, 9, ColumnType.TIMESTAMP, "timestamp")).isNull();
    }

    @Test
    void sourceTypesMapToStoreTypes() {
        assertThat(CopyService.columnType("integer")).isEqualTo(ColumnType.INTEGER);
        assertThat(CopyService.columnType("int unsigned")).isEqualTo(ColumnType.INTEGER);
        assertThat(CopyService.columnType("bigint unsigned")).isEqualTo(ColumnType.NUMBER);
        assertThat(CopyService.columnType("decimal(10,2)")).isEqualTo(ColumnType.NUMBER);
        assertThat(CopyService.columnType("double precision")).isEqualTo(ColumnType.NUMBER);
        assertThat(CopyService.columnType("tinyint(1)")).isEqualTo(ColumnType.BOOLEAN);
        assertThat(CopyService.columnType("bit")).isEqualTo(ColumnType.BOOLEAN);
        assertThat(CopyService.columnType("date")).isEqualTo(ColumnType.DATE);
        assertThat(CopyService.columnType("datetime2")).isEqualTo(ColumnType.TIMESTAMP);
        assertThat(CopyService.columnType("nvarchar(50)")).isEqualTo(ColumnType.TEXT);
        assertThat(CopyService.columnType(null)).isEqualTo(ColumnType.TEXT);
    }

    @Test
    void propertiesHaveSafeDefaultsAndBounds() {
        CopyProperties defaults = new CopyProperties(null, null, null, null, null);
        assertThat(defaults.defaultRowLimit()).isEqualTo(100_000);
        assertThat(defaults.maxRowLimit()).isEqualTo(1_000_000);
        assertThat(defaults.maxTotalBytes()).isEqualTo(1024L * 1024 * 1024);
        assertThat(defaults.fetchSize()).isEqualTo(1000);
        assertThat(defaults.statementTimeoutSeconds()).isEqualTo(600);
        CopyProperties small = new CopyProperties(500L, 100L, 0L, 1, 0);
        assertThat(small.defaultRowLimit()).isEqualTo(100);
        assertThat(small.maxTotalMb()).isEqualTo(1);
        assertThat(small.fetchSize()).isEqualTo(10);
        assertThat(small.statementTimeoutSeconds()).isEqualTo(1);
        assertThat(com.easybi.access.AccessPlanner.stricter(ColumnAction.MASK_LAST4, ColumnAction.HIDE))
                .isEqualTo(ColumnAction.HIDE);
        assertThat(com.easybi.access.AccessPlanner.stricter(ColumnAction.MASK_FULL, ColumnAction.MASK_LAST4))
                .isEqualTo(ColumnAction.MASK_FULL);
    }

    private static ResultSet rows(int n) throws Exception {
        ResultSet rs = mock(ResultSet.class);
        int[] row = {0};
        when(rs.next()).thenAnswer(i -> ++row[0] <= n);
        when(rs.getBigDecimal(1)).thenAnswer(i -> BigDecimal.valueOf(row[0]));
        when(rs.getString(2)).thenAnswer(i -> "row " + row[0]);
        return rs;
    }

    private static PreparedStatement statement(ResultSet rs) throws Exception {
        PreparedStatement st = mock(PreparedStatement.class);
        when(st.executeQuery()).thenReturn(rs);
        return st;
    }
}
