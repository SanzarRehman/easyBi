package com.easybi.catalog.scan;

import com.easybi.catalog.scan.SourceSnapshot.ColumnMeta;
import com.easybi.catalog.scan.SourceSnapshot.ObjectType;
import com.easybi.catalog.scan.SourceSnapshot.TableMeta;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ScanUnitTest {

    private static TableMeta table(String comment, Long rows, ColumnMeta... columns) {
        return new TableMeta("sales", "sales_order", ObjectType.TABLE, comment, null, rows, 8192L, List.of(columns),
                List.of(), List.of());
    }

    private static ColumnMeta column(String name, int ordinal, String type) {
        return new ColumnMeta(name, ordinal, type, null, null, null, true, null, null);
    }

    @Test
    void fingerprintIgnoresStatisticsButNotStructure() {
        TableMeta base = table("Orders", 10L, column("id", 1, "bigint"));

        assertThat(table("Orders", 99_999L, column("id", 1, "bigint")).fingerprint())
                .as("row estimate is a statistic, not structure").isEqualTo(base.fingerprint());
        assertThat(table("Orders", 10L, column("id", 1, "integer")).fingerprint())
                .as("type change").isNotEqualTo(base.fingerprint());
        assertThat(table("Orders!", 10L, column("id", 1, "bigint")).fingerprint())
                .as("comment change").isNotEqualTo(base.fingerprint());
        assertThat(table("Orders", 10L, column("id", 1, "bigint"), column("x", 2, "text")).fingerprint())
                .as("added column").isNotEqualTo(base.fingerprint());
    }

    @Test
    void fingerprintDoesNotDependOnColumnListOrder() {
        TableMeta a = table(null, null, column("a", 1, "int"), column("b", 2, "int"));
        TableMeta b = table(null, null, column("b", 2, "int"), column("a", 1, "int"));
        assertThat(a.fingerprint()).isEqualTo(b.fingerprint());
        assertThat(a.columns()).extracting(ColumnMeta::name).containsExactly("a", "b");
    }

    @Test
    void schemaFilterUsesLikePatternsAndExclusionWins() {
        SchemaFilter filter = new SchemaFilter(List.of("bpa_final%", "sales"), List.of("bpa_final_3"));

        assertThat(filter.accepts("bpa_final_1")).isTrue();
        assertThat(filter.accepts("sales")).isTrue();
        assertThat(filter.accepts("bpa_final_3")).isFalse();
        assertThat(filter.accepts("hr")).isFalse();
        assertThat(filter.accepts("Sales")).as("case-sensitive, like Postgres identifiers").isFalse();
    }

    @Test
    void schemaFilterTreatsRegexCharactersLiterally() {
        SchemaFilter filter = new SchemaFilter(List.of("a.b"), List.of());
        assertThat(filter.accepts("a.b")).isTrue();
        assertThat(filter.accepts("axb")).isFalse();
    }

    @Test
    void emptySchemaFilterAcceptsEverything() {
        assertThat(SchemaFilter.all().accepts("anything")).isTrue();
    }

    @Test
    void searchTextSplitsIdentifiersIntoWords() {
        TableMeta t = new TableMeta("hr", "EmployeeHistory", ObjectType.TABLE, "Past jobs", null, null, null,
                List.of(column("DepartmentId", 1, "int"), column("joined_on", 2, "date"),
                        column("HTTPStatus", 3, "int")),
                List.of(), List.of());

        String text = SearchText.forTable(t, "AI: employment history");

        assertThat(text.split(" ")).contains("hr", "employeehistory", "employee", "history", "departmentid",
                "department", "id", "joined_on", "joined", "on", "http", "status", "past", "jobs", "employment");
    }

    @Test
    void canonicalIdsKeepCaseAndEscapeSlashes() {
        assertThat(CanonicalIds.table("primary", "hr", "Employee")).isEqualTo("primary/hr/Employee");
        assertThat(CanonicalIds.table("primary", "hr", "odd/name")).isEqualTo("primary/hr/odd%2Fname");
        assertThat(CanonicalIds.table("primary", "a%2Fb", "t")).isEqualTo("primary/a%252Fb/t");
    }

    @Test
    void mapsPostgresCodes() {
        assertThat(PostgresMetadataAdapter.objectType("p")).isEqualTo(ObjectType.PARTITIONED_TABLE);
        assertThat(PostgresMetadataAdapter.constraintType("f")).isEqualTo(SourceSnapshot.ConstraintType.FOREIGN_KEY);
        assertThatThrownBy(() -> PostgresMetadataAdapter.objectType("S")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void describeReportsRootCauseWithoutStack() {
        RuntimeException e = new RuntimeException("outer", new IllegalStateException("connection refused"));
        assertThat(ScanService.describe(e)).isEqualTo("IllegalStateException: connection refused");
    }
}
