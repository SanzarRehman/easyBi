package com.easybi;

import com.easybi.catalog.scan.ScanService.ScanType;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.mock.web.MockHttpSession;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Connections through the API, and one scenario every live database must pass identically: a scanned catalog
 * with its foreign key, a joined dataset, aggregates, time grains, every filter kind (with LIKE wildcards in the
 * values), NULLS LAST ordering, limits, row-level security, masking and the secured table preview.
 *
 * <p>Fixture, per engine: {@code customer(cust_id, cust_name, region, email, vip)} with Ann (NORTH, VIP),
 * Bob (SOUTH) and Cid (NORTH, no email); {@code orders(order_id, customer_ref -> customer, order_date, amount,
 * note)} with 1: Ann 2024-01-15 100 'rush', 2: Ann 2024-02-10 50 null, 3: Bob 2024-01-20 70 '50% off',
 * 4: Cid 2024-02-05 30 'gift_wrap'.
 */
public abstract class ConnectionTestSupport extends SemanticTestSupport {

    /** Creates a connection as the administrator; returns its JSON. */
    protected JsonNode createConnection(String type, String name, Map<String, Object> config,
                                        Map<String, Object> secrets) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("type", type);
        body.put("name", name);
        body.put("config", config);
        if (secrets != null) {
            body.put("secrets", secrets);
        }
        return body(post(admin, "/api/connections", body), 201);
    }

    protected long tableOf(String key, String schema, String table) {
        return platform.sql("select t.id from bi_table t join bi_schema s on s.id = t.schema_id "
                        + "where s.source_id = ? and s.name = ? and t.name = ? and t.status = 'ACTIVE'")
                .params(key, schema, table).query(Long.class).single();
    }

    protected static Map<String, Object> q(long dataset, List<?> dimensions, List<?> measures, List<?> filters) {
        Map<String, Object> q = new LinkedHashMap<>();
        q.put("datasetId", dataset);
        q.put("dimensions", dimensions);
        q.put("measures", measures);
        q.put("filters", filters);
        return q;
    }

    protected static Map<String, Object> dim(String field) {
        return Map.of("field", field);
    }

    protected static Map<String, Object> filter(String field, String operator, Object... values) {
        return Map.of("field", field, "operator", operator, "values", List.of(values));
    }

    protected static final Map<String, Object> ROW_COUNT = Map.of("aggregation", "COUNT");

    /** Rows with numbers as plain decimals (engines differ in scale), for exact comparisons. */
    protected static List<List<String>> plainRows(JsonNode result) {
        List<List<String>> out = new ArrayList<>();
        result.get("rows").forEach(row -> {
            List<String> cells = new ArrayList<>();
            row.forEach(cell -> cells.add(cell.isNull() ? null : cell.isNumber()
                    ? cell.decimalValue().stripTrailingZeros().toPlainString() : cell.asString()));
            out.add(cells);
        });
        return out;
    }

    private long count(long dataset, Map<String, Object> filter) {
        JsonNode result = query(admin, q(dataset, List.of(), List.of(ROW_COUNT), List.of(filter)));
        return result.get("rows").get(0).get(0).asLong();
    }

    /** The shared scenario. {@code schema} is the schema (MySQL: database) holding the fixture tables. */
    /** Scans a connection now, waiting while another scan (e.g. one started through the API) finishes. */
    protected void scanNow(String key) {
        for (int attempt = 0; ; attempt++) {
            try {
                scans.runScanNow(key, ScanType.INCREMENTAL, "test");
                return;
            } catch (com.easybi.catalog.scan.ScanService.ScanAlreadyRunningException e) {
                if (attempt > 100) {
                    throw e;
                }
                try {
                    Thread.sleep(100);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw e;
                }
            }
        }
    }

    protected void securedQueriesWorkOn(String key, String schema) {
        scanNow(key);
        long customer = tableOf(key, schema, "customer");
        long orders = tableOf(key, schema, "orders");

        long ordersDs = createDataset(admin, Map.of("workspaceId", workspace, "name", unique("Orders"), "tables",
                List.of(Map.of("alias", "orders", "tableId", orders),
                        Map.of("alias", "customer", "tableId", customer, "parentAlias", "orders",
                                "joinType", "LEFT"))));
        assertThat(post(admin, "/api/datasets/" + ordersDs + "/publish", Map.of())).hasStatus(204);

        Map<String, Object> byRegion = q(ordersDs, List.of(dim("region")),
                List.of(Map.of("field", "amount", "aggregation", "SUM")), List.of());
        assertThat(plainRows(query(admin, byRegion))).containsExactly(List.of("NORTH", "180"),
                List.of("SOUTH", "70"));
        JsonNode monthly = query(admin, q(ordersDs, List.of(Map.of("field", "order_date", "timeGrain", "MONTH")),
                List.of(Map.of("field", "amount", "aggregation", "SUM")), List.of()));
        assertThat(plainRows(monthly)).containsExactly(List.of("2024-01-01", "170"), List.of("2024-02-01", "80"));
        assertThat(plainRows(query(admin, q(ordersDs, List.of(Map.of("field", "order_date", "timeGrain", "WEEK")),
                List.of(ROW_COUNT), List.of())))).as("weeks start on Monday")
                .containsExactly(List.of("2024-01-15", "2"), List.of("2024-02-05", "2"));
        assertThat(plainRows(query(admin, q(ordersDs, List.of(Map.of("field", "order_date", "timeGrain",
                "QUARTER")), List.of(ROW_COUNT), List.of())))).containsExactly(List.of("2024-01-01", "4"));
        assertThat(plainRows(query(admin, q(ordersDs, List.of(), List.of(Map.of("field", "amount",
                "aggregation", "AVG")), List.of())))).containsExactly(List.of("62.5"));

        Map<Map<String, Object>, Integer> cases = new LinkedHashMap<>();
        cases.put(filter("note", "CONTAINS", "50%"), 1);
        cases.put(filter("note", "CONTAINS", "_"), 1);
        cases.put(filter("note", "STARTS_WITH", "GIFT_"), 1);
        cases.put(filter("note", "IS_NULL"), 1);
        cases.put(filter("note", "NEQ", "rush"), 3);
        cases.put(filter("vip", "EQ", true), 2);
        cases.put(filter("amount", "GT", 60), 2);
        cases.put(filter("amount", "BETWEEN", 30, "70"), 3);
        cases.put(filter("order_date", "EQ", "2024-01-15"), 1);
        cases.put(filter("order_date", "BETWEEN", "2024-02-01", "2024-02-29"), 2);
        cases.put(filter("region", "IN", "NORTH", "WEST"), 3);
        cases.put(filter("cust_name", "CONTAINS", "AN"), 2);
        cases.put(filter("cust_name", "EQ", "x' or '1'='1"), 0);
        cases.forEach((f, expected) -> assertThat(count(ordersDs, f)).as(f.toString()).isEqualTo(expected.longValue()));
        assertThat(detail(post(admin, "/api/query", q(ordersDs, List.of(), List.of(ROW_COUNT),
                List.of(filter("amount", "EQ", "abc")))), 400)).contains("does not match the type");

        Map<String, Object> notes = q(ordersDs, List.of(dim("note")), List.of(), List.of());
        assertThat(plainRows(query(admin, notes))).as("nulls last").containsExactly(List.of("50% off"),
                List.of("gift_wrap"), List.of("rush"), java.util.Arrays.asList((String) null));
        notes.put("sort", List.of(Map.of("field", "note", "direction", "DESC")));
        assertThat(plainRows(query(admin, notes))).as("nulls last when descending too").containsExactly(
                List.of("rush"), List.of("gift_wrap"), List.of("50% off"), java.util.Arrays.asList((String) null));
        Map<String, Object> limited = q(ordersDs, List.of(dim("order_id")), List.of(), List.of());
        limited.put("limit", 2);
        JsonNode truncated = query(admin, limited);
        assertThat(plainRows(truncated)).containsExactly(List.of("1"), List.of("2"));
        assertThat(truncated.get("truncated").asBoolean()).isTrue();

        // Row and column security on the customer table.
        long region = id(post(admin, "/api/access/attributes", Map.of("name", "region", "sourceType", "MANUAL")),
                201);
        id(post(admin, "/api/access/row-policies", Map.of("tableId", customer, "column", "region",
                "attributeId", region, "exemptRoles", List.of("PLATFORM_ADMIN"))), 201);
        id(post(admin, "/api/access/column-policies", Map.of("tableId", customer, "column", "email",
                "action", "MASK_LAST4")), 201);
        MockHttpSession analyst = member("VIEWER", "ANALYST");
        setValues(userId(analyst), region, List.of("NORTH"));

        long customersDs = createDataset(admin, Map.of("workspaceId", workspace, "name", unique("Customers"),
                "tables", List.of(Map.of("alias", "customer", "tableId", customer),
                        Map.of("alias", "orders", "tableId", orders, "parentAlias", "customer"))));
        assertThat(post(admin, "/api/datasets/" + customersDs + "/publish", Map.of())).hasStatus(204);
        JsonNode secured = query(analyst, q(customersDs, List.of(dim("cust_name"), dim("email")),
                List.of(Map.of("field", "amount", "aggregation", "SUM")), List.of()));
        assertThat(plainRows(secured)).containsExactly(List.of("Ann", "•".repeat(11) + ".com", "150"),
                java.util.Arrays.asList("Cid", null, "30"));
        assertThat(secured.get("columns").get(1).get("masked").asBoolean()).isTrue();
        assertThat(plainRows(query(analyst, q(customersDs, List.of(dim("cust_name")), List.of(),
                List.of(filter("cust_name", "EQ", "Bob")))))).as("filters cannot reach hidden rows").isEmpty();
        assertThat(plainRows(query(analyst, q(customersDs, List.of(), List.of(ROW_COUNT),
                List.of(filter("email", "CONTAINS", "bob")))))).as("nor masked values")
                .containsExactly(List.of("0"));
        assertThat(plainRows(query(admin, q(customersDs, List.of(dim("cust_name")), List.of(), List.of()))))
                .as("the exempt administrator sees every customer")
                .containsExactly(List.of("Ann"), List.of("Bob"), List.of("Cid"));

        JsonNode preview = body(get(analyst, "/api/catalog/tables/" + customer + "/preview"), 200);
        assertThat(preview.get("rows")).hasSize(2);
        assertThat(preview.get("rowFilters")).hasSize(1);
        assertThat(preview.toString()).doesNotContain("ann@example.com").doesNotContain("Bob");
        assertThat(body(get(admin, "/api/catalog/tables/" + orders + "/preview?rows=3"), 200).get("rows"))
                .hasSize(3);
    }
}
