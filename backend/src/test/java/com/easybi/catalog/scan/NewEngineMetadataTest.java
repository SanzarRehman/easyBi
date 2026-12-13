package com.easybi.catalog.scan;

import com.easybi.catalog.scan.SnowflakeMetadataAdapter.KeyRow;
import com.easybi.catalog.scan.SourceSnapshot.ConstraintMeta;
import com.easybi.catalog.scan.SourceSnapshot.ConstraintType;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** The pure parts of the Oracle and Snowflake catalog readers (Redshift reuses PostgreSQL type names). */
class NewEngineMetadataTest {

    @Test
    void oracleTypesKeepTheirPrecisionAndLength() {
        assertThat(OracleMetadataAdapter.dataType("NUMBER", null, 12, 2)).isEqualTo("number(12,2)");
        assertThat(OracleMetadataAdapter.dataType("NUMBER", null, 10, null)).isEqualTo("number(10,0)");
        assertThat(OracleMetadataAdapter.dataType("NUMBER", null, null, 0)).isEqualTo("number(38,0)");
        assertThat(OracleMetadataAdapter.dataType("NUMBER", null, null, null)).isEqualTo("number");
        assertThat(OracleMetadataAdapter.dataType("VARCHAR2", 40, null, null)).isEqualTo("varchar2(40)");
        assertThat(OracleMetadataAdapter.dataType("NCHAR", 2, null, null)).isEqualTo("nchar(2)");
        assertThat(OracleMetadataAdapter.dataType("TIMESTAMP(6) WITH TIME ZONE", null, null, 6))
                .isEqualTo("timestamp(6) with time zone");
        assertThat(OracleMetadataAdapter.dataType("CLOB", 4000, null, null)).isEqualTo("clob");
        assertThat(OracleMetadataAdapter.dataType(null, null, null, null)).isEqualTo("unknown");
        assertThat(OracleMetadataAdapter.USER_SCHEMAS).contains("oracle_maintained = 'N'");
    }

    @Test
    void snowflakeTypesAndKeysFromShowCommands() {
        assertThat(SnowflakeMetadataAdapter.dataType("NUMBER", null, 38, 0)).isEqualTo("number(38,0)");
        assertThat(SnowflakeMetadataAdapter.dataType("TEXT", 16777216, null, null)).isEqualTo("varchar(16777216)");
        assertThat(SnowflakeMetadataAdapter.dataType("TEXT", null, null, null)).isEqualTo("varchar");
        assertThat(SnowflakeMetadataAdapter.dataType("TIMESTAMP_NTZ", null, null, 9)).isEqualTo("timestamp_ntz");
        assertThat(SnowflakeMetadataAdapter.dataType("VARIANT", null, null, null)).isEqualTo("variant");

        List<KeyRow> rows = List.of(
                new KeyRow("SALES", "ORDER_LINE", "FK_LINE_ORDER", ConstraintType.FOREIGN_KEY, 2, "ORDER_DAY",
                        "SALES", "ORDERS", "DAY"),
                new KeyRow("SALES", "ORDER_LINE", "FK_LINE_ORDER", ConstraintType.FOREIGN_KEY, 1, "ORDER_ID",
                        "SALES", "ORDERS", "ID"),
                new KeyRow("SALES", "ORDERS", "PK_ORDERS", ConstraintType.PRIMARY_KEY, 2, "DAY", null, null, null),
                new KeyRow("SALES", "ORDERS", "PK_ORDERS", ConstraintType.PRIMARY_KEY, 1, "ID", null, null, null),
                new KeyRow("STAGE", "RAW", "PK_RAW", ConstraintType.PRIMARY_KEY, 1, "ID", null, null, null));
        Map<String, List<ConstraintMeta>> byTable = SnowflakeMetadataAdapter.constraints(rows,
                SchemaFilter.exactly("SALES"));
        assertThat(byTable).hasSize(2).doesNotContainKey(CatalogRows.key("STAGE", "RAW"));
        ConstraintMeta pk = byTable.get(CatalogRows.key("SALES", "ORDERS")).getFirst();
        assertThat(pk.type()).isEqualTo(ConstraintType.PRIMARY_KEY);
        assertThat(pk.columns()).containsExactly("ID", "DAY");
        ConstraintMeta fk = byTable.get(CatalogRows.key("SALES", "ORDER_LINE")).getFirst();
        assertThat(fk.columns()).containsExactly("ORDER_ID", "ORDER_DAY");
        assertThat(fk.refTable()).isEqualTo("ORDERS");
        assertThat(fk.refColumns()).containsExactly("ID", "DAY");
    }
}
