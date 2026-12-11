package com.easybi.dataset;

import com.easybi.SemanticTestSupport;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;

/** Building datasets: suggestions from foreign keys, validation against the catalog, lifecycle and permissions. */
class DatasetIT extends SemanticTestSupport {

    @Test
    void suggestionsFollowForeignKeysBothWaysAndProposeFields() {
        JsonNode s = body(get(admin, "/api/datasets/suggest?tableId=" + tableId("sales", "sales_order")), 200);
        assertThat(s.get("alias").asString()).isEqualTo("sales_order");
        Map<String, JsonNode> fields = byName(s.get("fields"), "column");
        assertThat(fields.get("total_amount").get("role").asString()).isEqualTo("MEASURE");
        assertThat(fields.get("total_amount").get("aggregation").asString()).isEqualTo("SUM");
        assertThat(fields.get("total_amount").get("format").asString()).isEqualTo("CURRENCY");
        assertThat(fields.get("customer_id").get("role").asString()).isEqualTo("DIMENSION");
        assertThat(fields.get("order_date").get("format").asString()).isEqualTo("DATE");
        assertThat(fields.get("id").get("aggregation").asString()).isEqualTo("NONE");

        Map<String, JsonNode> joins = byName(s.get("joins"), "table");
        JsonNode customer = joins.get("customer");
        assertThat(customer.get("direction").asString()).isEqualTo("OUTGOING");
        assertThat(customer.get("cardinality").asString()).isEqualTo("MANY_TO_ONE");
        assertThat(customer.get("joinColumns").get(0).get("parentColumn").asString()).isEqualTo("customer_id");
        assertThat(customer.get("joinColumns").get(0).get("childColumn").asString()).isEqualTo("id");
        assertThat(byName(customer.get("fields"), "column")).as("the joined key repeats the parent's key")
                .doesNotContainKey("id").containsKey("full_name");
        JsonNode lines = joins.get("order_line");
        assertThat(lines.get("direction").asString()).isEqualTo("INCOMING");
        assertThat(lines.get("cardinality").asString()).isEqualTo("ONE_TO_MANY");
        assertThat(lines.get("joinColumns").get(0).get("parentColumn").asString()).isEqualTo("id");
        assertThat(lines.get("joinColumns").get(0).get("childColumn").asString()).isEqualTo("order_id");

        JsonNode product = body(get(admin, "/api/datasets/suggest?tableId=" + tableId("inventory", "product")), 200);
        assertThat(byName(product.get("joins"), "table")).containsKeys("order_line", "transfer");
        assertThat(get(admin, "/api/datasets/suggest?tableId=999999")).hasStatus(404);
    }

    @Test
    void aDatasetBuiltFromTablesAloneGetsEveryColumnAsAField() {
        long id = createDataset(admin, ordersDataset("LEFT"));
        JsonNode d = body(get(admin, "/api/datasets/" + id), 200);

        assertThat(d.get("status").asString()).isEqualTo("DRAFT");
        assertThat(d.get("myRole").asString()).isEqualTo("ADMIN");
        Map<String, JsonNode> tables = byName(d.get("tables"), "alias");
        assertThat(tables.get("orders").get("parentAlias").isNull()).isTrue();
        assertThat(tables.get("customer").get("relationship").asString()).isEqualTo("FOREIGN_KEY");
        assertThat(tables.get("customer").get("joinType").asString()).isEqualTo("LEFT");
        assertThat(tables.get("customer").get("cardinality").asString()).isEqualTo("MANY_TO_ONE");
        assertThat(tables.get("lines").get("cardinality").asString()).isEqualTo("ONE_TO_MANY");
        assertThat(tables.get("product").get("parentAlias").asString()).isEqualTo("lines");

        List<String> names = new ArrayList<>();
        d.get("fields").forEach(f -> names.add(f.get("name").asString()));
        assertThat(names).containsExactly("id", "customer_id", "order_date", "total_amount", "status", "full_name",
                "region", "line_no", "product_id", "quantity", "sku", "product_name");
        JsonNode amount = byName(d.get("fields"), "name").get("total_amount");
        assertThat(amount.get("dataType").asString()).isEqualTo("NUMBER");
        assertThat(amount.get("sourceType").asString()).isEqualTo("numeric(12,2)");
        assertThat(amount.get("access").asString()).isEqualTo("VISIBLE");
        assertThat(d.get("warnings").toString()).contains("one-to-many");
        assertThat(platform.sql("select count(*) from audit_event where action = 'DATASET_CREATED' and object_id = ?")
                .param(String.valueOf(id)).query(Long.class).single()).isEqualTo(1L);
    }

    @Test
    void explicitFieldsAreValidated() {
        long orders = tableId("sales", "sales_order");
        Map<String, Object> base = Map.of("alias", "o", "tableId", orders);
        assertThat(detail(post(admin, "/api/datasets/validate", request(List.of(base), List.of(
                Map.of("tableAlias", "o", "column", "total_amount", "name", "Revenue")))), 400))
                .contains("must start with a letter");
        assertThat(detail(post(admin, "/api/datasets/validate", request(List.of(base), List.of(
                Map.of("tableAlias", "o", "column", "status", "role", "MEASURE", "aggregation", "SUM")))), 400))
                .contains("SUM cannot be applied");
        assertThat(detail(post(admin, "/api/datasets/validate", request(List.of(base), List.of(
                Map.of("tableAlias", "o", "column", "status", "aggregation", "COUNT")))), 400))
                .contains("dimension");
        assertThat(detail(post(admin, "/api/datasets/validate", request(List.of(base), List.of(
                Map.of("tableAlias", "o", "column", "nope")))), 400)).contains("has no column 'nope'");
        assertThat(detail(post(admin, "/api/datasets/validate", request(List.of(base), List.of(
                Map.of("tableAlias", "x", "column", "status")))), 400)).contains("unknown table alias");
        assertThat(detail(post(admin, "/api/datasets/validate", request(List.of(base), List.of(
                Map.of("tableAlias", "o", "column", "status", "name", "state"),
                Map.of("tableAlias", "o", "column", "order_date", "name", "state")))),
                400)).contains("Two fields are named 'state'", "o.status", "o.order_date");
        assertThat(detail(post(admin, "/api/datasets/validate", request(List.of(base), List.of())), 400))
                .contains("at least one field");

        JsonNode ok = body(post(admin, "/api/datasets/validate", request(List.of(base), List.of(
                Map.of("tableAlias", "o", "column", "total_amount", "name", "revenue", "label", "Revenue",
                        "aggregation", "AVG", "format", "NUMBER"),
                Map.of("tableAlias", "o", "column", "status", "role", "MEASURE")))), 200);
        Map<String, JsonNode> fields = byName(ok.get("fields"), "name");
        assertThat(fields.get("revenue").get("aggregation").asString()).isEqualTo("AVG");
        assertThat(fields.get("revenue").get("role").asString()).isEqualTo("MEASURE");
        assertThat(fields.get("status").get("aggregation").asString()).as("text measure counts")
                .isEqualTo("COUNT");
    }

    @Test
    void explicitFieldsWithoutNamesGetUniqueNamesLikeDefaultFields() {
        List<Map<String, Object>> tables = List.of(
                Map.of("alias", "orders", "tableId", tableId("sales", "sales_order")),
                Map.of("alias", "customer", "tableId", tableId("sales", "customer"), "parentAlias", "orders"));
        Map<String, Object> request = request(tables, List.of(
                Map.of("tableAlias", "orders", "column", "id"),
                Map.of("tableAlias", "customer", "column", "id"),
                Map.of("tableAlias", "orders", "column", "status", "name", ""),
                Map.of("tableAlias", "orders", "column", "status", "role", "MEASURE"),
                Map.of("tableAlias", "customer", "column", "region", "name", "id_2"),
                Map.of("tableAlias", "orders", "column", "customer_id")));

        JsonNode validated = body(post(admin, "/api/datasets/validate", request), 200);
        List<String> names = new ArrayList<>();
        validated.get("fields").forEach(f -> names.add(f.get("name").asString()));
        assertThat(names).as("explicit names are kept; missing ones are made unique like default fields")
                .containsExactly("id", "customer_id", "status", "status_2", "id_2", "customer_id_2");

        long id = createDataset(admin, request);
        Map<String, JsonNode> fields = byName(body(get(admin, "/api/datasets/" + id), 200).get("fields"), "name");
        assertThat(fields.get("customer_id").get("tableAlias").asString()).isEqualTo("customer");
        assertThat(fields.get("customer_id").get("column").asString()).isEqualTo("id");
        assertThat(fields.get("customer_id").get("label").asString()).as("renamed joined field").startsWith("Customer ");
        assertThat(fields.get("customer_id_2").get("column").asString()).isEqualTo("customer_id");
        assertThat(fields.get("status_2").get("role").asString()).isEqualTo("MEASURE");
        assertThat(query(admin, Map.of("datasetId", id, "dimensions", List.of(Map.of("field", "customer_id")),
                "measures", List.of(Map.of("field", "status_2")))).get("rowCount").asInt()).isPositive();

        String clash = detail(post(admin, "/api/datasets", request(tables, List.of(
                Map.of("tableAlias", "orders", "column", "status", "name", "name"),
                Map.of("tableAlias", "customer", "column", "full_name", "name", "name")))), 400);
        assertThat(clash).contains("Two fields are named 'name'", "orders.status (sales.sales_order)",
                "customer.full_name (sales.customer)");
    }

    @Test
    void joinsMustFollowAForeignKeyOrBeDeclaredExplicitly() {
        long orders = tableId("sales", "sales_order");
        long customer = tableId("sales", "customer");
        long product = tableId("inventory", "product");
        Map<String, Object> base = Map.of("alias", "o", "tableId", orders);

        assertThat(detail(post(admin, "/api/datasets/validate", request(List.of(base,
                Map.of("alias", "p", "tableId", product, "parentAlias", "o")), null)), 400))
                .contains("No foreign key links");
        assertThat(detail(post(admin, "/api/datasets/validate", request(List.of(base,
                Map.of("alias", "c", "tableId", customer, "parentAlias", "nope")), null)), 400))
                .contains("must join to a table listed before it");
        assertThat(detail(post(admin, "/api/datasets/validate", request(List.of(
                Map.of("alias", "o", "tableId", orders, "parentAlias", "x")), null)), 400)).contains("base table");
        assertThat(detail(post(admin, "/api/datasets/validate", request(List.of(base,
                Map.of("alias", "o", "tableId", customer, "parentAlias", "o")), null)), 400)).contains("alias 'o'");
        assertThat(detail(post(admin, "/api/datasets/validate", request(List.of(base,
                Map.of("alias", "Bad Alias", "tableId", customer, "parentAlias", "o")), null)), 400))
                .contains("must start with a letter");
        assertThat(detail(post(admin, "/api/datasets/validate", request(List.of(
                Map.of("tableId", 999999)), null)), 400)).contains("does not exist");

        // Declared by hand: needs join type and cardinality, and matching column types.
        Map<String, Object> manual = new HashMap<>(Map.of("alias", "p", "tableId", product, "parentAlias", "o",
                "joinColumns", List.of(Map.of("parentColumn", "customer_id", "childColumn", "id"))));
        assertThat(detail(post(admin, "/api/datasets/validate", request(List.of(base, manual), null)), 400))
                .contains("declare its join type and cardinality");
        manual.put("joinType", "INNER");
        manual.put("cardinality", "MANY_TO_ONE");
        JsonNode ok = body(post(admin, "/api/datasets/validate", request(List.of(base, manual), null)), 200);
        assertThat(ok.get("tables").get(1).get("relationship").asString()).isEqualTo("MANUAL");
        assertThat(ok.get("warnings").toString()).contains("declared by hand");
        manual.put("joinColumns", List.of(Map.of("parentColumn", "status", "childColumn", "id")));
        assertThat(detail(post(admin, "/api/datasets/validate", request(List.of(base, manual), null)), 400))
                .contains("the types differ");

        // Two keys between the same tables: the author must choose.
        long transfer = tableId("inventory", "transfer");
        long warehouse = tableId("inventory", "warehouse");
        Map<String, Object> transferBase = Map.of("alias", "t", "tableId", transfer);
        assertThat(detail(post(admin, "/api/datasets/validate", request(List.of(transferBase,
                Map.of("alias", "w", "tableId", warehouse, "parentAlias", "t")), null)), 400))
                .contains("more than one foreign key");
        JsonNode chosen = body(post(admin, "/api/datasets/validate", request(List.of(transferBase,
                Map.of("alias", "src", "tableId", warehouse, "parentAlias", "t", "joinColumns",
                        List.of(Map.of("parentColumn", "from_warehouse_id", "childColumn", "id")))), null)), 200);
        assertThat(chosen.get("tables").get(1).get("relationship").asString()).isEqualTo("FOREIGN_KEY");
        assertThat(chosen.get("tables").get(1).get("joinType").asString()).isEqualTo("LEFT");

        // The reverse direction of a key is a one-to-many join.
        JsonNode reverse = body(post(admin, "/api/datasets/validate", request(List.of(
                Map.of("alias", "c", "tableId", customer),
                Map.of("alias", "o", "tableId", orders, "parentAlias", "c")), null)), 200);
        assertThat(reverse.get("tables").get(1).get("cardinality").asString()).isEqualTo("ONE_TO_MANY");
    }

    @Test
    void draftsArePrivateToContributorsAndPublishingIsForAdmins() {
        MockHttpSession contributor = member("CONTRIBUTOR", "BI_DEVELOPER");
        MockHttpSession viewer = member("VIEWER", "ANALYST");
        MockHttpSession outsider = member(null, "ANALYST");
        Map<String, Object> request = ordersDataset("LEFT");
        long id = createDataset(contributor, request);

        assertThat(listNames(viewer)).doesNotContain((String) request.get("name"));
        assertThat(get(viewer, "/api/datasets/" + id)).hasStatus(404);
        assertThat(get(outsider, "/api/datasets/" + id)).hasStatus(404);
        assertThat(post(contributor, "/api/datasets/" + id + "/publish", Map.of())).hasStatus(403);
        assertThat(post(admin, "/api/datasets/" + id + "/publish", Map.of())).hasStatus(204);
        assertThat(listNames(viewer)).contains((String) request.get("name"));
        assertThat(body(get(viewer, "/api/datasets/" + id), 200).get("status").asString()).isEqualTo("PUBLISHED");
        assertThat(get(outsider, "/api/datasets/" + id)).as("outsiders never see it").hasStatus(404);

        Map<String, Object> renamed = new HashMap<>(request);
        renamed.put("name", unique("Renamed"));
        assertThat(put(contributor, "/api/datasets/" + id, renamed)).as("published: admins only").hasStatus(403);
        assertThat(put(viewer, "/api/datasets/" + id, renamed)).hasStatus(403);
        assertThat(put(admin, "/api/datasets/" + id, renamed)).hasStatus(204);
        JsonNode changed = body(get(admin, "/api/datasets/" + id), 200);
        assertThat(changed.get("name").asString()).isEqualTo(renamed.get("name"));
        assertThat(changed.get("revision").asInt()).isEqualTo(2);

        assertThat(post(admin, "/api/datasets/" + id + "/unpublish", Map.of())).hasStatus(204);
        assertThat(put(contributor, "/api/datasets/" + id, request)).as("draft again").hasStatus(204);
        assertThat(delete(contributor, "/api/datasets/" + id)).hasStatus(403);
        assertThat(delete(admin, "/api/datasets/" + id)).hasStatus(204);
        assertThat(get(admin, "/api/datasets/" + id)).hasStatus(404);
    }

    @Test
    void onlyCatalogReadersWhoContributeCanBuild() {
        MockHttpSession platformViewer = member("CONTRIBUTOR", "VIEWER");
        MockHttpSession workspaceViewer = member("VIEWER", "ANALYST");
        MockHttpSession outsider = member(null, "BI_DEVELOPER");
        Map<String, Object> request = ordersDataset("LEFT");

        assertThat(post(platformViewer, "/api/datasets", request)).hasStatus(403);
        assertThat(get(platformViewer, "/api/datasets/suggest?tableId=" + tableId("sales", "customer")))
                .hasStatus(403);
        assertThat(post(workspaceViewer, "/api/datasets", request)).hasStatus(403);
        assertThat(post(outsider, "/api/datasets", request)).hasStatus(404);
        assertThat(post(admin, "/api/datasets", Map.of("name", "x", "tables", List.of()))).as("no workspace")
                .hasStatus(400);

        createDataset(admin, request);
        assertThat(post(admin, "/api/datasets", request)).as("names are unique per workspace").hasStatus(409);
    }

    @Test
    void fieldsShowWhatTheCallerMaySeeAndListsAreSearchable() {
        columnPolicy("sales", "customer", "full_name", "HIDE");
        columnPolicy("sales", "sales_order", "status", "MASK_FULL");
        MockHttpSession analyst = member("CONTRIBUTOR", "ANALYST");
        Map<String, Object> request = ordersDataset("LEFT");
        long id = createDataset(analyst, request);

        Map<String, JsonNode> fields = byName(body(get(analyst, "/api/datasets/" + id), 200).get("fields"), "name");
        assertThat(fields.get("full_name").get("access").asString()).isEqualTo("HIDDEN");
        assertThat(fields.get("status").get("access").asString()).isEqualTo("MASKED");
        assertThat(fields.get("region").get("access").asString()).isEqualTo("VISIBLE");

        JsonNode found = body(get(analyst, "/api/datasets?workspaceId=" + workspace + "&q=product_name"), 200);
        assertThat(found).hasSize(1);
        assertThat(found.get(0).get("fieldCount").asInt()).isEqualTo(12);
        assertThat(found.get(0).get("baseTable").asString()).isEqualTo("sales.sales_order");
        assertThat(body(get(analyst, "/api/datasets?workspaceId=" + workspace + "&q=zzz_nothing"), 200)).isEmpty();
    }

    // ---- helpers ----------------------------------------------------------------------------------------------

    private Map<String, Object> request(List<Map<String, Object>> tables, List<Map<String, Object>> fields) {
        Map<String, Object> request = new HashMap<>();
        request.put("workspaceId", workspace);
        request.put("name", unique("ds"));
        request.put("tables", tables);
        request.put("fields", fields);
        return request;
    }

    private List<String> listNames(MockHttpSession session) {
        List<String> names = new ArrayList<>();
        body(get(session, "/api/datasets?workspaceId=" + workspace), 200)
                .forEach(d -> names.add(d.get("name").asString()));
        return names;
    }

    private static Map<String, JsonNode> byName(JsonNode array, String key) {
        Map<String, JsonNode> map = new HashMap<>();
        array.forEach(n -> map.put(n.get(key).asString(), n));
        return map;
    }
}
