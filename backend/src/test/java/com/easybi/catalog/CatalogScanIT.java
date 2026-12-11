package com.easybi.catalog;

import com.easybi.IntegrationTest;
import com.easybi.catalog.CatalogViews.ColumnView;
import com.easybi.catalog.CatalogViews.ConstraintView;
import com.easybi.catalog.CatalogViews.ScanChangeView;
import com.easybi.catalog.CatalogViews.ScanJobView;
import com.easybi.catalog.CatalogViews.SearchResult;
import com.easybi.catalog.CatalogViews.TableDetail;
import com.easybi.catalog.CatalogViews.TableHit;
import com.easybi.catalog.scan.PostgresMetadataAdapter;
import com.easybi.catalog.scan.SchemaFilter;
import com.easybi.catalog.scan.ScanService;
import com.easybi.catalog.scan.ScanService.ScanType;
import com.easybi.catalog.scan.SourceSnapshot;
import com.easybi.catalog.scan.SourceSnapshot.ConstraintType;
import com.easybi.catalog.scan.SourceSnapshot.ObjectType;
import com.easybi.catalog.scan.SourceSnapshot.TableMeta;
import com.easybi.connection.SourceRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

class CatalogScanIT extends IntegrationTest {

    @Autowired
    ScanService scans;

    @Autowired
    CatalogQueryService catalog;

    @Autowired
    SourceRegistry sources;

    PostgresMetadataAdapter adapter;

    @Autowired
    JdbcClient platform;

    @BeforeEach
    void catalogIsCurrent() {
        adapter = new PostgresMetadataAdapter(sources.forKey("test").jdbc());
        scans.runScanNow(ScanType.INCREMENTAL, "test");
    }

    // ---- extraction -------------------------------------------------------------------------------------------

    @Test
    void readsTablesViewsKeysAndCommentsFromTheSource() {
        SourceSnapshot snapshot = adapter.readSnapshot(new SchemaFilter(List.of("sales", "inventory", "hr"), List.of()));

        assertThat(snapshot.schemas()).extracting(SourceSnapshot.SchemaMeta::name)
                .containsExactlyInAnyOrder("sales", "inventory", "hr");
        assertThat(snapshot.tables()).extracting(t -> t.schema() + "." + t.name())
                .contains("sales.customer", "sales.sales_order", "sales.order_line", "sales.customer_revenue",
                        "sales.web_event", "inventory.product", "hr.Employee", "hr.odd/name")
                .as("partitions are folded into their parent").doesNotContain("sales.web_event_2026");

        TableMeta order = find(snapshot, "sales", "sales_order");
        assertThat(order.objectType()).isEqualTo(ObjectType.TABLE);
        assertThat(order.columns()).extracting(SourceSnapshot.ColumnMeta::name)
                .containsExactly("id", "customer_id", "order_date", "total_amount", "status");
        SourceSnapshot.ColumnMeta amount = order.columns().get(3);
        assertThat(amount.dataType()).isEqualTo("numeric(12,2)");
        assertThat(amount.numericPrecision()).isEqualTo(12);
        assertThat(amount.numericScale()).isEqualTo(2);
        assertThat(amount.nullable()).isFalse();
        assertThat(order.constraints()).anySatisfy(k -> {
            assertThat(k.type()).isEqualTo(ConstraintType.FOREIGN_KEY);
            assertThat(k.columns()).containsExactly("customer_id");
            assertThat(k.refSchema() + "." + k.refTable()).isEqualTo("sales.customer");
            assertThat(k.refColumns()).containsExactly("id");
        });
        assertThat(order.constraints()).anySatisfy(k -> assertThat(k.type()).isEqualTo(ConstraintType.CHECK));
        assertThat(order.indexes()).anySatisfy(i -> {
            assertThat(i.name()).isEqualTo("ix_sales_order_date");
            assertThat(i.columns()).containsExactly("order_date");
        });

        TableMeta line = find(snapshot, "sales", "order_line");
        assertThat(line.constraints()).anySatisfy(k -> {
            assertThat(k.type()).isEqualTo(ConstraintType.PRIMARY_KEY);
            assertThat(k.columns()).containsExactly("order_id", "line_no");
        });
        assertThat(line.constraints()).anySatisfy(k ->
                assertThat(k.refSchema() + "." + k.refTable()).isEqualTo("inventory.product"));

        TableMeta customer = find(snapshot, "sales", "customer");
        assertThat(customer.comment()).isEqualTo("People and companies that buy from us");
        assertThat(customer.columns().get(2).comment()).isEqualTo("Sales region");
        assertThat(customer.columns().get(2).defaultValue()).isEqualTo("'NORTH'::text");
        assertThat(customer.columns().get(1).charLength()).isEqualTo(120);
        assertThat(customer.rowEstimate()).as("estimate from planner statistics").isEqualTo(2L);

        assertThat(find(snapshot, "sales", "customer_revenue").objectType()).isEqualTo(ObjectType.VIEW);
        assertThat(find(snapshot, "sales", "customer_revenue").viewDefinition()).containsIgnoringCase("sum(");
        assertThat(find(snapshot, "sales", "web_event").objectType()).isEqualTo(ObjectType.PARTITIONED_TABLE);
        assertThat(find(snapshot, "hr", "Employee").columns()).extracting(SourceSnapshot.ColumnMeta::name)
                .containsExactly("EmployeeId", "DepartmentId", "joinedOn");
    }

    @Test
    void schemaFilterLimitsWhatIsRead() {
        SourceSnapshot snapshot = adapter.readSnapshot(new SchemaFilter(List.of("%"), List.of("sales", "hr")));
        assertThat(snapshot.tables()).allSatisfy(t -> assertThat(t.schema()).isNotIn("sales", "hr"));
        assertThat(snapshot.tables()).extracting(TableMeta::name).contains("product");
    }

    @Test
    void sourceConnectionCannotWrite() {
        assertThatThrownBy(() -> sources.forKey("test").jdbc()
                .sql("insert into sales.customer values (99, 'x', 'N')").update())
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("read-only");
    }

    // ---- scanning ---------------------------------------------------------------------------------------------

    @Test
    void repeatedScansDoNotDuplicateAnything() {
        long tables = count("bi_table");
        long columns = count("bi_column");
        long constraints = count("bi_constraint");

        long full = scans.runScanNow(ScanType.FULL, "test");
        long incremental = scans.runScanNow(ScanType.INCREMENTAL, "test");

        assertThat(count("bi_table")).isEqualTo(tables);
        assertThat(count("bi_column")).isEqualTo(columns);
        assertThat(count("bi_constraint")).isEqualTo(constraints);
        ScanJobView fullJob = catalog.scanJob(full).orElseThrow();
        assertThat(fullJob.status()).isEqualTo("SUCCEEDED");
        assertThat(fullJob.added()).isZero();
        ScanJobView incrementalJob = catalog.scanJob(incremental).orElseThrow();
        assertThat(incrementalJob.added()).isZero();
        assertThat(incrementalJob.changed()).isZero();
        assertThat(incrementalJob.removed()).isZero();
        assertThat(incrementalJob.unchanged()).isEqualTo(incrementalJob.tables());
        assertThat(incrementalJob.sourceVersion()).startsWith("PostgreSQL");
    }

    @Test
    void incrementalScanDetectsAddedChangedAndRemovedTables() {
        String schema = unique("scratch");
        sourceFixture.execute("create schema " + schema + "; create table " + schema + ".item (id int primary key)");

        long added = scans.runScanNow(ScanType.INCREMENTAL, "test");
        assertThat(changes(added)).contains("ADDED test/" + schema, "ADDED test/" + schema + "/item");

        sourceFixture.execute("alter table " + schema + ".item add column label text");
        long changed = scans.runScanNow(ScanType.INCREMENTAL, "test");
        assertThat(changes(changed)).containsExactly("CHANGED test/" + schema + "/item");
        long itemId = tableId(schema, "item");
        assertThat(catalog.table(itemId).orElseThrow().columns()).extracting(ColumnView::name)
                .containsExactly("id", "label");

        sourceFixture.execute("drop schema " + schema + " cascade");
        long removed = scans.runScanNow(ScanType.INCREMENTAL, "test");
        assertThat(changes(removed)).contains("REMOVED test/" + schema, "REMOVED test/" + schema + "/item");
        assertThat(catalog.table(itemId).orElseThrow().status()).as("kept for lineage, marked removed")
                .isEqualTo("REMOVED");

        sourceFixture.execute("create schema " + schema + "; create table " + schema + ".item (id int primary key)");
        long restored = scans.runScanNow(ScanType.INCREMENTAL, "test");
        assertThat(changes(restored)).contains("RESTORED test/" + schema + "/item");
        assertThat(tableId(schema, "item")).as("same catalog identity after restore").isEqualTo(itemId);
        sourceFixture.execute("drop schema " + schema + " cascade");
    }

    @Test
    void scansCannotOverlap() {
        long blocker = platform.sql("""
                        insert into bi_scan_job (source_id, scan_type, status, triggered_by)
                        values ('test', 'FULL', 'RUNNING', 'test') returning id""")
                .query(Long.class).single();
        try {
            assertThatThrownBy(() -> scans.runScanNow(ScanType.INCREMENTAL, "test"))
                    .isInstanceOf(ScanService.ScanAlreadyRunningException.class);
        } finally {
            platform.sql("delete from bi_scan_job where id = ?").param(blocker).update();
        }
    }

    @Test
    void adminStartsAScanThroughTheApiAndItCompletes() throws InterruptedException {
        MockHttpSession admin = loginAsAdmin();
        MvcTestResult started = mvc.post().uri("/api/catalog/scans").session(admin).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"type\":\"INCREMENTAL\"}").exchange();
        assertThat(started).hasStatus(202);
        long id = json.readTree(started.getResponse().getContentAsByteArray()).get("id").asLong();

        Instant deadline = Instant.now().plus(Duration.ofSeconds(30));
        String status = "RUNNING";
        while ("RUNNING".equals(status) && Instant.now().isBefore(deadline)) {
            Thread.sleep(100);
            status = catalog.scanJob(id).orElseThrow().status();
        }
        assertThat(status).isEqualTo("SUCCEEDED");

        MvcTestResult second = mvc.get().uri("/api/catalog/scans/" + id).session(admin).exchange();
        assertThat(second).hasStatusOk().bodyJson().extractingPath("$.status").isEqualTo("SUCCEEDED");
        assertThat(platform.sql("select count(*) from audit_event where action = 'METADATA_SCAN_SUCCEEDED' "
                + "and object_id = ?").param(String.valueOf(id)).query(Long.class).single()).isEqualTo(1L);
    }

    // ---- reading the catalog ----------------------------------------------------------------------------------

    @Test
    void tableDetailShowsKeysAndRelationshipsBothWays() {
        TableDetail order = catalog.table(tableId("sales", "sales_order")).orElseThrow();
        assertThat(order.canonicalId()).isEqualTo("test/sales/sales_order");
        assertThat(order.columns()).filteredOn(ColumnView::primaryKey).extracting(ColumnView::name)
                .containsExactly("id");
        assertThat(order.columns()).filteredOn(ColumnView::foreignKey).extracting(ColumnView::name)
                .containsExactly("customer_id");
        ConstraintView fk = order.constraints().stream().filter(k -> k.type().equals("FOREIGN_KEY"))
                .findFirst().orElseThrow();
        assertThat(fk.refTableId()).isEqualTo(tableId("sales", "customer"));

        TableDetail customer = catalog.table(tableId("sales", "customer")).orElseThrow();
        assertThat(customer.referencedBy()).extracting(r -> r.schema() + "." + r.table())
                .contains("sales.sales_order");
        assertThat(customer.table().comment()).isEqualTo("People and companies that buy from us");
    }

    @Test
    void searchFindsTablesByPlainWordsAndTypos() {
        SearchResult words = catalog.search("sales order", 10);
        assertThat(words.tables()).extracting(TableHit::name).first().isEqualTo("sales_order");

        SearchResult typo = catalog.search("custmer", 10);
        assertThat(typo.tables()).extracting(TableHit::name).contains("customer");

        SearchResult typoInsideLongName = catalog.search("revenu", 10);
        assertThat(typoInsideLongName.tables()).extracting(TableHit::name).contains("customer_revenue");

        SearchResult byComment = catalog.search("companies", 10);
        assertThat(byComment.tables()).extracting(TableHit::name).contains("customer");

        SearchResult column = catalog.search("region", 10);
        assertThat(column.columns()).anySatisfy(c -> {
            assertThat(c.table()).isEqualTo("customer");
            assertThat(c.name()).isEqualTo("region");
        });

        SearchResult split = catalog.search("department", 10);
        assertThat(split.tables()).extracting(TableHit::name).contains("Employee");
    }

    @Test
    void searchIgnoresQuerySyntaxCharacters() {
        SearchResult result = catalog.search("sales & | ! ( ) ' : *", 10);
        assertThat(result.tables()).isNotEmpty();
        assertThat(catalog.search("  &&& ", 10).tables()).isEmpty();
    }

    @Test
    void overviewAndSchemaListingCountObjects() {
        CatalogViews.Overview overview = catalog.overview();
        assertThat(overview.tables()).isGreaterThanOrEqualTo(7);
        assertThat(overview.views()).isGreaterThanOrEqualTo(1);
        assertThat(overview.foreignKeys()).isGreaterThanOrEqualTo(3);
        assertThat(overview.lastScan()).isNotNull();

        assertThat(catalog.schemas()).anySatisfy(s -> {
            assertThat(s.name()).isEqualTo("sales");
            assertThat(s.views()).isEqualTo(1);
        });
        long salesId = catalog.schemas().stream().filter(s -> s.name().equals("sales")).findFirst().orElseThrow().id();
        CatalogViews.Page<CatalogViews.TableSummary> page = catalog.tables(salesId, "order", 0, 1);
        assertThat(page.total()).isEqualTo(2);
        assertThat(page.items()).hasSize(1);
        assertThat(catalog.tables(salesId, "100%_", 0, 10).total()).as("LIKE characters are literal").isZero();
    }

    // ---- helpers ----------------------------------------------------------------------------------------------

    private static TableMeta find(SourceSnapshot snapshot, String schema, String table) {
        return snapshot.tables().stream().filter(t -> t.schema().equals(schema) && t.name().equals(table))
                .findFirst().orElseThrow(() -> new AssertionError("missing " + schema + "." + table));
    }

    private long count(String table) {
        return platform.sql("select count(*) from " + table).query(Long.class).single();
    }

    private long tableId(String schema, String table) {
        return platform.sql("select t.id from bi_table t join bi_schema s on s.id = t.schema_id "
                        + "where s.name = ? and t.name = ?")
                .params(schema, table).query(Long.class).single();
    }

    private List<String> changes(long scanId) {
        return catalog.scanChanges(scanId, 100).stream()
                .map((ScanChangeView c) -> c.changeType() + " " + c.canonicalId()).toList();
    }
}
