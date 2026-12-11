package com.easybi.virtualtable;

import com.easybi.SemanticTestSupport;
import com.easybi.catalog.scan.ScanService.ScanType;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;

/** Custom SQL tables on the PostgreSQL source: validation, catalog, datasets, joins, security, drift and audit. */
class VirtualTableIT extends SemanticTestSupport {

    private long connectionId() {
        return platform.sql("select id from data_connection where key = 'test'").query(Long.class).single();
    }

    private Map<String, Object> create(String name, String sql) {
        Map<String, Object> body = new HashMap<>();
        body.put("connectionId", connectionId());
        body.put("name", name);
        body.put("description", "Accounts with their balance band");
        body.put("sql", sql);
        return body;
    }

    private static final String ACCOUNTS = """
            -- one row per account
            select a.id as account_id, a.region, a.account_number, a.balance,
                   case when a.balance >= 300 then 'HIGH' else 'LOW' end as band
            from sales.account a -- trailing comment""";

    @Test
    void customSqlTablesWorkLikeTablesWithSecurityOnTop() {
        String name = unique("acct").toLowerCase();
        JsonNode created = body(post(admin, "/api/virtual-tables", create(name, ACCOUNTS)), 201);
        long id = created.get("id").asLong();
        long tableId = created.get("catalogTableId").asLong();
        assertThat(created.get("status").asString()).isEqualTo("OK");
        assertThat(created.get("schema").asString()).isEqualTo("easybi_virtual");
        assertThat(created.get("columns")).extracting(c -> c.get("name").asString() + ":" + c.get("dataType")
                .asString()).containsExactly("account_id:integer", "region:text", "account_number:text",
                "balance:numeric", "band:text");
        assertThat(countAudit("VIRTUAL_TABLE_CREATED", id)).isEqualTo(1);
        assertThat(body(get(admin, "/api/catalog/schemas"), 200).toString()).contains("\"easybi_virtual\"");

        JsonNode catalog = body(get(admin, "/api/catalog/tables/" + tableId), 200);
        assertThat(catalog.get("table").get("objectType").asString()).isEqualTo("VIRTUAL");
        assertThat(catalog.toString()).doesNotContain("sales.account a");

        // Scans leave custom SQL tables alone.
        scans.runScanNow(ScanType.FULL, "test");
        assertThat(platform.sql("select status from bi_table where id = ?").param(tableId).query(String.class)
                .single()).isEqualTo("ACTIVE");

        // A dataset over it, joined by hand to a real table, queried with a row policy on the custom table.
        Map<String, Object> dataset = Map.of("workspaceId", workspace, "name", unique("Accounts"), "tables", List.of(
                Map.of("alias", "acct", "tableId", tableId),
                Map.of("alias", "real", "tableId", tableId("sales", "account"), "parentAlias", "acct",
                        "joinType", "INNER", "cardinality", "ONE_TO_ONE",
                        "joinColumns", List.of(Map.of("parentColumn", "account_id", "childColumn", "id")))));
        long datasetId = createDataset(admin, dataset);
        Map<String, Object> byBand = Map.of("datasetId", datasetId, "dimensions", List.of(Map.of("field", "band")),
                "measures", List.of(Map.of("field", "balance", "aggregation", "SUM")));
        assertThat(rows(query(admin, byBand))).containsExactlyInAnyOrder(List.of("HIGH", "1200.0"), List.of("LOW", "300.0"));

        long region = attribute(unique("region"));
        id(post(admin, "/api/access/row-policies", Map.of("tableId", tableId, "column", "region",
                "attributeId", region, "exemptRoles", List.of("PLATFORM_ADMIN"))), 201);
        id(post(admin, "/api/access/column-policies", Map.of("tableId", tableId, "column", "account_number",
                "action", "MASK_LAST4")), 201);
        MockHttpSession analyst = member("VIEWER", "ANALYST");
        setValues(userId(analyst), region, List.of("NORTH"));
        assertThat(post(admin, "/api/datasets/" + datasetId + "/publish",
                Map.of("acknowledgeUnverifiedJoins", true)).getResponse().getStatus()).isLessThan(300);
        assertThat(rows(query(analyst, byBand))).as("the row policy on the custom table restricts its rows")
                .containsExactlyInAnyOrder(List.of("HIGH", "300.0"), List.of("LOW", "300.0"));

        JsonNode preview = body(get(analyst, "/api/catalog/tables/" + tableId + "/preview?rows=10"), 200);
        assertThat(preview.get("rows")).hasSize(3);
        assertThat(preview.toString()).doesNotContain("1111222233334444").contains("4444");

        JsonNode explained = body(post(admin, "/api/query/explain", byBand), 200);
        assertThat(explained.get("sql").asString()).contains("from sales.account a").contains("as \"t0\"");

        // Drift: the source changes under the SQL.
        sourceFixture.execute("alter table sales.account add column opened date");
        try {
            JsonNode unchanged = body(post(admin, "/api/virtual-tables/" + id + "/refresh", Map.of()), 200);
            assertThat(unchanged.get("status").asString()).as("explicit columns do not drift").isEqualTo("OK");
            JsonNode updated = body(put(admin, "/api/virtual-tables/" + id, Map.of("description", "All columns",
                    "sql", "select * from sales.account")), 200);
            assertThat(updated.get("columns")).hasSize(6);
            assertThat(countAudit("VIRTUAL_TABLE_UPDATED", id)).isEqualTo(1);
            sourceFixture.execute("alter table sales.account drop column opened");
            JsonNode drifted = body(post(admin, "/api/virtual-tables/" + id + "/refresh", Map.of()), 200);
            assertThat(drifted.get("status").asString()).isEqualTo("SOURCE_CHANGED");
            assertThat(drifted.get("drift").get("removed").toString()).contains("opened");
            assertThat(platform.sql("select count(*) from bi_column where table_id = ?").param(tableId)
                    .query(Long.class).single()).isEqualTo(5);
        } finally {
            sourceFixture.execute("alter table sales.account drop column if exists opened");
        }

        sourceFixture.execute("create table sales.vt_temp (id int)");
        long tempId = body(post(admin, "/api/virtual-tables", create(unique("tmp").toLowerCase(),
                "select id from sales.vt_temp")), 201).get("id").asLong();
        sourceFixture.execute("drop table sales.vt_temp");
        JsonNode broken = body(post(admin, "/api/virtual-tables/" + tempId + "/refresh", Map.of()), 200);
        assertThat(broken.get("status").asString()).isEqualTo("ERROR");
        assertThat(broken.get("lastError").asString()).contains("vt_temp");
        assertThat(delete(admin, "/api/virtual-tables/" + tempId)).hasStatus(204);

        assertThat(delete(admin, "/api/virtual-tables/" + id)).as("a dataset uses it").hasStatus(409);
        assertThat(delete(admin, "/api/virtual-tables/" + id + "?force=true")).hasStatus(204);
        assertThat(countAudit("VIRTUAL_TABLE_DELETED", id)).isEqualTo(1);
        assertThat(body(post(admin, "/api/query", byBand), 409).toString()).contains("no longer exists");

        // The custom SQL schema only shows while it holds a custom SQL table (other tests may still have some).
        long remaining = platform.sql("select count(*) from bi_table where object_type = 'VIRTUAL' and status = 'ACTIVE'")
                .query(Long.class).single();
        String schemas = body(get(admin, "/api/catalog/schemas"), 200).toString();
        if (remaining == 0) {
            assertThat(schemas).doesNotContain("\"easybi_virtual\"");
        } else {
            assertThat(schemas).contains("\"easybi_virtual\"");
        }
    }

    @Test
    void onlyAuthorsWriteAndUnsafeSqlIsRefused() {
        MockHttpSession analyst = member(null, "ANALYST");
        // Custom SQL bypasses the policies of the tables it reads, so only data and platform admins author it.
        MockHttpSession bi = member(null, "BI_DEVELOPER");
        MockHttpSession developer = member(null, "DATA_ADMIN");
        MockHttpSession steward = member(null, "DATA_STEWARD");
        String name = unique("dev").toLowerCase();
        assertThat(post(analyst, "/api/virtual-tables", create(name, "select 1 as one"))).hasStatus(403);
        assertThat(get(analyst, "/api/virtual-tables")).hasStatus(403);
        assertThat(post(steward, "/api/virtual-tables", create(name, "select 1 as one"))).hasStatus(403);
        assertThat(post(bi, "/api/virtual-tables", create(name, "select 1 as one"))).hasStatus(403);
        assertThat(post(bi, "/api/virtual-tables/validate", Map.of("connectionId", 1, "sql", "select 1 as one")))
                .hasStatus(403);
        assertThat(get(bi, "/api/virtual-tables")).hasStatus(200);
        long id = body(post(developer, "/api/virtual-tables", create(name, "select 1 as one;")), 201)
                .get("id").asLong();
        assertThat(body(get(steward, "/api/virtual-tables/" + id), 200).get("sql").asString())
                .isEqualTo("select 1 as one");
        assertThat(detail(post(developer, "/api/virtual-tables", create(name, "select 2 as two")), 409))
                .contains("already");

        JsonNode bad = body(post(developer, "/api/virtual-tables", create("x_" + name,
                "select * from sales.customer; delete from sales.customer")), 400);
        assertThat(bad.get("errors").get(0).get("code").asString()).isEqualTo("MULTIPLE_STATEMENTS");
        for (String sql : List.of("delete from sales.customer", "select pg_sleep(1)",
                "select * into tmp_copy from sales.customer", "select * from sales.customer for update",
                "select 1, 2", "select 1 as a, 2 as a")) {
            assertThat(post(developer, "/api/virtual-tables", create("y_" + name, sql))).as(sql).hasStatus(400);
        }
        JsonNode missing = body(post(developer, "/api/virtual-tables", create("z_" + name,
                "select * from sales.no_such_table")), 400);
        assertThat(missing.get("errors").get(0).get("code").asString()).isEqualTo("SQL_FAILED");
        assertThat(post(developer, "/api/virtual-tables", create("Bad Name", "select 1 as one"))).hasStatus(400);

        long region = attribute(unique("region"));
        rowPolicy("sales", "account", "region", region);
        JsonNode validation = body(post(developer, "/api/virtual-tables/validate", Map.of("connectionId",
                connectionId(), "sql", "select region, count(*) as n from sales.account group by region")), 200);
        assertThat(validation.get("columns")).hasSize(2);
        assertThat(validation.get("tables").toString()).contains("sales.account");
        assertThat(validation.get("warnings").toString()).contains("do not apply inside custom SQL");
    }
}
