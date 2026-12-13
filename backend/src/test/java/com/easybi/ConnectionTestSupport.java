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

    /** Rows with numbers rounded to 4 decimals (engines differ in the scale of divisions). */
    private static List<List<String>> roundedRows(JsonNode result) {
        List<List<String>> out = new ArrayList<>();
        result.get("rows").forEach(row -> {
            List<String> cells = new ArrayList<>();
            row.forEach(cell -> cells.add(cell.isNull() ? null : cell.isNumber() ? cell.decimalValue()
                    .setScale(4, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
                    : cell.asString()));
            out.add(cells);
        });
        return out;
    }

    private static Map<String, Object> amount(String modifier, Object... options) {
        Map<String, Object> spec = new LinkedHashMap<>();
        spec.put("type", modifier);
        for (int i = 0; i < options.length; i += 2) {
            spec.put((String) options[i], options[i + 1]);
        }
        return Map.of("field", "amount", "aggregation", "SUM", "modifier", spec);
    }

    /**
     * Measure modifiers, HAVING, top N with others and calculated fields on a live engine. Runs after
     * {@link #securedQueriesWorkOn}, reusing its region row policy and masked email.
     */
    protected void analyticQueriesWorkOn(String key, String schema) {
        long customer = tableOf(key, schema, "customer");
        long orders = tableOf(key, schema, "orders");
        long ordersDs = createDataset(admin, Map.of("workspaceId", workspace, "name", unique("Orders"), "tables",
                List.of(Map.of("alias", "orders", "tableId", orders),
                        Map.of("alias", "customer", "tableId", customer, "parentAlias", "orders",
                                "joinType", "LEFT"))));
        assertThat(post(admin, "/api/datasets/" + ordersDs + "/publish", Map.of())).hasStatus(204);
        Map<String, Object> month = Map.of("field", "order_date", "timeGrain", "MONTH");
        Map<String, Object> sum = Map.of("field", "amount", "aggregation", "SUM");

        assertThat(roundedRows(query(admin, q(ordersDs, List.of(month), List.of(sum,
                amount("RUNNING_TOTAL"), amount("PREVIOUS_PERIOD_DIFFERENCE"),
                amount("PREVIOUS_PERIOD_PERCENT_CHANGE"), amount("LAST_YEAR_VALUE")), List.of()))))
                .containsExactly(java.util.Arrays.asList("2024-01-01", "170", "170", null, null, null),
                        java.util.Arrays.asList("2024-02-01", "80", "250", "-90", "-0.5294", null));
        assertThat(roundedRows(query(admin, q(ordersDs, List.of(dim("region"), month), List.of(
                amount("RUNNING_TOTAL"), amount("MOVING_AVERAGE", "periods", 2),
                amount("RANK", "partitionBy", List.of("region"))), List.of()))))
                .containsExactly(List.of("NORTH", "2024-01-01", "100", "100", "1"),
                        List.of("NORTH", "2024-02-01", "180", "90", "2"), List.of("SOUTH", "2024-01-01", "70", "70", "1"));

        Map<String, Object> regions = q(ordersDs, List.of(dim("region")), List.of(sum,
                amount("PERCENT_OF_TOTAL"), amount("DENSE_RANK", "direction", "ASC")), List.of());
        assertThat(roundedRows(query(admin, regions))).containsExactly(List.of("NORTH", "180", "0.72", "2"),
                List.of("SOUTH", "70", "0.28", "1"));
        regions.put("having", List.of(Map.of("field", "amount__sum", "operator", "GT", "values", List.of(100))));
        assertThat(roundedRows(query(admin, regions))).as("HAVING on a plain measure runs before modifiers")
                .containsExactly(List.of("NORTH", "180", "1", "1"));
        Map<String, Object> top = q(ordersDs, List.of(dim("cust_name")), List.of(sum), List.of());
        top.put("topN", Map.of("field", "amount", "aggregation", "SUM", "n", 1, "others", true));
        assertThat(roundedRows(query(admin, top))).containsExactly(List.of("Ann", "150"), List.of("Others", "100"));

        Map<String, Object> calculated = q(ordersDs, List.of(dim("size"), dim("label")), List.of(
                Map.of("field", "average"), Map.of("field", "days"), Map.of("field", "months")), List.of(
                filter("unnoted", "EQ", true)));
        calculated.put("calculatedFields", List.of(
                Map.of("name", "size", "expression", "IF([amount] >= 70, 'big', 'small')"),
                Map.of("name", "label", "expression", "CONCAT(UPPER(LEFT([cust_name], 2)), '-', MONTH([order_date]))"),
                Map.of("name", "average", "expression", "ROUND(SUM([amount]) / COUNT(), 1)"),
                Map.of("name", "days", "expression", "DATEDIFF('day', [order_date], '2024-03-01') "
                        + "+ DATEDIFF('week', '2024-01-01', [order_date])"),
                Map.of("name", "months", "expression", "DATEDIFF('month', '2023-12-31', [order_date]) "
                        + "+ LENGTH(TRIM(COALESCE([note], ' none ')))"),
                Map.of("name", "unnoted", "expression", "[note] IS NULL OR [note] NOT IN ('rush') "
                        + "AND YEAR(DATE_TRUNC('month', [order_date])) = 2024")));
        assertThat(roundedRows(query(admin, calculated))).containsExactly(
                List.of("big", "BO-1", "70", "43", "8"), List.of("small", "AN-2", "50", "25", "6"),
                List.of("small", "CI-2", "30", "30", "11"));

        // Row security and masking still hold.
        long region = platform.sql("select id from security_attribute where name = 'region'").query(Long.class)
                .single();
        MockHttpSession analyst = member("VIEWER", "ANALYST");
        setValues(userId(analyst), region, List.of("NORTH"));
        long customersDs = createDataset(admin, Map.of("workspaceId", workspace, "name", unique("Customers"),
                "tables", List.of(Map.of("alias", "customer", "tableId", customer),
                        Map.of("alias", "orders", "tableId", orders, "parentAlias", "customer"))));
        assertThat(post(admin, "/api/datasets/" + customersDs + "/publish", Map.of())).hasStatus(204);
        assertThat(roundedRows(query(analyst, q(customersDs, List.of(dim("cust_name")), List.of(sum,
                amount("PERCENT_OF_TOTAL")), List.of())))).containsExactly(List.of("Ann", "150", "0.8333"),
                List.of("Cid", "30", "0.1667"));
        // Customers counted next to their order amounts: added up apart (multi-fact), so no customer counts twice.
        Map<String, Object> customersAndAmounts = q(customersDs, List.of(dim("region")), List.of(
                Map.of("aggregation", "COUNT"), sum, amount("PERCENT_OF_TOTAL")), List.of());
        assertThat(roundedRows(query(analyst, customersAndAmounts))).containsExactly(
                List.of("NORTH", "2", "180", "1"));
        JsonNode multiFact = query(admin, customersAndAmounts);
        assertThat(roundedRows(multiFact)).containsExactly(List.of("NORTH", "2", "180", "0.72"),
                List.of("SOUTH", "1", "70", "0.28"));
        assertThat(multiFact.get("sql").asString()).contains(" union all ");
        Map<String, Object> others = q(customersDs, List.of(dim("cust_name")), List.of(sum), List.of());
        others.put("topN", Map.of("field", "amount__sum", "n", 1, "others", true));
        assertThat(roundedRows(query(analyst, others))).containsExactly(List.of("Ann", "150"),
                List.of("Others", "30"));
        Map<String, Object> emails = q(customersDs, List.of(), List.of(Map.of("field", "e")), List.of());
        emails.put("calculatedFields", List.of(Map.of("name", "e", "expression", "COUNT_DISTINCT([email])")));
        assertThat(roundedRows(query(analyst, emails))).containsExactly(List.of("1"));
        emails.put("calculatedFields", List.of(Map.of("name", "e", "expression", "SUM(LENGTH([email]))")));
        JsonNode masked = body(post(analyst, "/api/query", emails), 403);
        assertThat(masked.get("errors").get(0).get("code").asString()).isEqualTo("FIELD_MASKED");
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

    /**
     * A custom SQL table on the connection ({@code sql} reads the fixture and returns order_id, region and
     * amount), joined by hand to the real orders table, with a row policy on the custom table.
     */
    protected void customSqlTablesWorkOn(long connectionId, String key, String schema, String sql) {
        scanNow(key);
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("connectionId", connectionId);
        request.put("name", "order_regions");
        request.put("description", "Orders with the customer's region");
        request.put("sql", sql);
        JsonNode created = body(post(admin, "/api/virtual-tables", request), 201);
        assertThat(created.get("columns")).extracting(c -> c.get("name").asString())
                .containsExactly("order_id", "region", "amount");
        long table = created.get("catalogTableId").asLong();
        long dataset = createDataset(admin, Map.of("workspaceId", workspace, "name", unique("Regions"), "tables",
                List.of(Map.of("alias", "regions", "tableId", table),
                        Map.of("alias", "orders", "tableId", tableOf(key, schema, "orders"),
                                "parentAlias", "regions", "joinType", "INNER", "cardinality", "ONE_TO_ONE",
                                "joinColumns", List.of(Map.of("parentColumn", "order_id",
                                        "childColumn", "order_id"))))));
        assertThat(post(admin, "/api/datasets/" + dataset + "/publish",
                Map.of("acknowledgeUnverifiedJoins", true))).hasStatus(204);
        Map<String, Object> byRegion = q(dataset, List.of(dim("region")),
                List.of(Map.of("field", "amount", "aggregation", "SUM")), List.of());
        byRegion.put("sort", List.of(Map.of("field", "region", "direction", "ASC")));
        assertThat(plainRows(query(admin, byRegion))).containsExactly(List.of("NORTH", "180"),
                List.of("SOUTH", "70"));

        long region = id(post(admin, "/api/access/attributes", Map.of("name", unique("sqlregion"),
                "sourceType", "MANUAL")), 201);
        id(post(admin, "/api/access/row-policies", Map.of("tableId", table, "column", "region",
                "attributeId", region, "exemptRoles", List.of("PLATFORM_ADMIN"))), 201);
        MockHttpSession analyst = member("VIEWER", "ANALYST");
        setValues(userId(analyst), region, List.of("SOUTH"));
        assertThat(plainRows(query(analyst, byRegion))).containsExactly(List.of("SOUTH", "70"));
        assertThat(body(get(analyst, "/api/catalog/tables/" + table + "/preview"), 200).get("rows")).hasSize(1);

        long id = created.get("id").asLong();
        assertThat(body(post(admin, "/api/virtual-tables/" + id + "/refresh", Map.of()), 200)
                .get("status").asString()).isEqualTo("OK");
        scanNow(key);
        assertThat(body(get(admin, "/api/catalog/tables/" + table), 200).get("status").asString())
                .as("scans leave custom SQL tables alone").isEqualTo("ACTIVE");
        assertThat(delete(admin, "/api/virtual-tables/" + id + "?force=true")).hasStatus(204);
    }

    /** Import mode: the fixture's tables copied into the managed store, with their types, and queried there. */
    protected void copiesWorkOn(long connectionId, String key, String schema) {
        scanNow(key);
        long copyId = 0;
        for (String table : List.of("orders", "customer")) {
            JsonNode started = body(post(admin, "/api/connections/" + connectionId + "/copy/tables",
                    Map.of("sourceTableId", tableOf(key, schema, table))), 202);
            copyId = started.get("connectionId").asLong();
            JsonNode run = started;
            for (int i = 0; i < 600 && run.get("status").asString().equals("RUNNING"); i++) {
                try {
                    Thread.sleep(100);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                run = body(get(admin, "/api/connections/" + copyId + "/runs/" + started.get("id").asLong()), 200);
            }
            assertThat(run.get("status").asString()).as(run.toString()).isEqualTo("SUCCEEDED");
        }
        JsonNode orders = body(get(admin, "/api/connections/" + copyId + "/tables/orders"), 200);
        assertThat(orders.get("rowCount").asLong()).isEqualTo(4);
        assertThat(orders.get("columns")).extracting(c -> c.get("name").asString() + ":" + c.get("type").asString())
                .startsWith("order_id:INTEGER", "customer_ref:INTEGER", "order_date:DATE", "amount:NUMBER",
                        "note:TEXT");
        boolean timestamps = orders.get("columns").size() > 5;
        JsonNode customer = body(get(admin, "/api/connections/" + copyId + "/tables/customer"), 200);
        assertThat(customer.get("columns").get(4).get("type").asString()).isEqualTo("BOOLEAN");
        String copyKey = body(get(admin, "/api/connections/" + copyId), 200).get("key").asString();
        long copied = tableOf(copyKey, "conn_" + copyKey, "orders");
        long dataset = createDataset(admin, Map.of("workspaceId", workspace, "name", unique("Copied"), "tables",
                List.of(Map.of("alias", "orders", "tableId", copied), Map.of("alias", "customer", "tableId",
                        tableOf(copyKey, "conn_" + copyKey, "customer"), "parentAlias", "orders", "joinType", "LEFT",
                        "cardinality", "MANY_TO_ONE", "joinColumns", List.of(Map.of("parentColumn", "customer_ref",
                                "childColumn", "cust_id"))))));
        Map<String, Object> byRegion = q(dataset, List.of(dim("region")),
                List.of(Map.of("field", "amount", "aggregation", "SUM")), List.of());
        byRegion.put("sort", List.of(Map.of("field", "region", "direction", "ASC")));
        assertThat(plainRows(query(admin, byRegion))).containsExactly(List.of("NORTH", "180"),
                List.of("SOUTH", "70"));
        if (timestamps) {
            assertThat(orders.get("columns").get(5).get("type").asString()).isEqualTo("TIMESTAMP");
            assertThat(plainRows(query(admin, q(dataset, List.of(dim("created_at")), List.of(), List.of(
                    filter("order_id", "EQ", 1)))))).containsExactly(List.of("2024-01-15 10:00:00"));
        }
        assertThat(delete(admin, "/api/connections/" + copyId + "/tables/orders?force=true")).hasStatus(204);
        assertThat(delete(admin, "/api/connections/" + copyId + "/tables/customer?force=true")).hasStatus(204);
    }
}
