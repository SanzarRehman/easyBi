package com.easybi.query;

import com.easybi.SemanticTestSupport;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The query engine against the source fixture: real SQL, real row and column policies. Orders 1-4 are dated
 * relative to today; orders 10-14 are in 2024. Customer 1 (Acme) is NORTH, customer 2 (Globex) SOUTH.
 */
class QueryIT extends SemanticTestSupport {

    private static final Map<String, Object> ROW_COUNT = Map.of("aggregation", "COUNT");

    private long dataset(String customerJoin) {
        long id = createDataset(admin, ordersDataset(customerJoin));
        assertThat(post(admin, "/api/datasets/" + id + "/publish", Map.of())).hasStatus(204);
        return id;
    }

    private static Map<String, Object> q(long dataset, List<?> dimensions, List<?> measures, List<?> filters) {
        Map<String, Object> q = new LinkedHashMap<>();
        q.put("datasetId", dataset);
        q.put("dimensions", dimensions);
        q.put("measures", measures);
        q.put("filters", filters);
        return q;
    }

    private static Map<String, Object> dim(String field) {
        return Map.of("field", field);
    }

    private static Map<String, Object> filter(String field, String operator, Object... values) {
        return Map.of("field", field, "operator", operator, "values", List.of(values));
    }

    private static final Map<String, Object> YEAR_2024 = filter("order_date", "BETWEEN", "2024-01-01", "2024-12-31");

    @Test
    void aggregatesFormatsAndShowsSqlOnlyToAdministrators() {
        long ds = dataset("LEFT");
        Map<String, Object> query = q(ds, List.of(dim("status")), List.of(dim("total_amount")), List.of(YEAR_2024));
        query.put("sort", List.of(Map.of("field", "total_amount", "direction", "DESC")));
        JsonNode result = query(admin, query);

        assertThat(rows(result)).containsExactly(List.of("COMPLETED", "70.0"), List.of("CANCELLED", "50.0"),
                List.of("OPEN", "30.0"));
        assertThat(result.get("rows").get(0).get(1).isNumber()).isTrue();
        JsonNode amount = result.get("columns").get(1);
        assertThat(amount.get("name").asString()).isEqualTo("total_amount__sum");
        assertThat(amount.get("label").asString()).isEqualTo("Total Amount");
        assertThat(amount.get("role").asString()).isEqualTo("MEASURE");
        assertThat(amount.get("format").asString()).isEqualTo("CURRENCY");
        assertThat(amount.get("masked").asBoolean()).isFalse();
        assertThat(result.get("rowCount").asInt()).isEqualTo(3);
        assertThat(result.get("truncated").asBoolean()).isFalse();
        assertThat(result.get("executedAt").asString()).isNotBlank();
        assertThat(result.get("sql").asString()).contains("\"sales\".\"sales_order\"")
                .as("only the tables it needs").doesNotContain("customer", "order_line", "product");

        MockHttpSession analyst = member("VIEWER", "ANALYST");
        assertThat(query(analyst, query).get("sql").isNull()).isTrue();

        Map<String, Object> limited = q(ds, List.of(dim("id")), List.of(), List.of());
        limited.put("limit", 3);
        JsonNode truncated = query(admin, limited);
        assertThat(truncated.get("rowCount").asInt()).isEqualTo(3);
        assertThat(truncated.get("truncated").asBoolean()).isTrue();
        assertThat(rows(truncated)).containsExactly(List.of("1"), List.of("2"), List.of("3"));
    }

    @Test
    void timeGrainsGroupByPeriodStart() {
        long ds = dataset("LEFT");
        Map<String, List<List<String>>> expected = Map.of(
                "DAY", List.of(List.of("2024-01-15", "10.0"), List.of("2024-01-20", "20.0"),
                        List.of("2024-02-03", "30.0"), List.of("2024-05-10", "40.0"), List.of("2024-11-30", "50.0")),
                "WEEK", List.of(List.of("2024-01-15", "30.0"), List.of("2024-01-29", "30.0"),
                        List.of("2024-05-06", "40.0"), List.of("2024-11-25", "50.0")),
                "MONTH", List.of(List.of("2024-01-01", "30.0"), List.of("2024-02-01", "30.0"),
                        List.of("2024-05-01", "40.0"), List.of("2024-11-01", "50.0")),
                "QUARTER", List.of(List.of("2024-01-01", "60.0"), List.of("2024-04-01", "40.0"),
                        List.of("2024-10-01", "50.0")),
                "YEAR", List.of(List.of("2024-01-01", "150.0")));
        expected.forEach((grain, rows) -> {
            JsonNode result = query(admin, q(ds, List.of(Map.of("field", "order_date", "timeGrain", grain)),
                    List.of(dim("total_amount")), List.of(YEAR_2024)));
            assertThat(rows(result)).as(grain).isEqualTo(rows);
            assertThat(result.get("columns").get(0).get("dataType").asString()).isEqualTo("DATE");
        });
    }

    @Test
    void everyFilterOperatorRunsOnTheSource() {
        long ds = dataset("LEFT");
        Map<Map<String, Object>, Integer> cases = new LinkedHashMap<>();
        cases.put(filter("status", "EQ", "COMPLETED"), 5);
        cases.put(filter("status", "NEQ", "COMPLETED"), 4);
        cases.put(filter("status", "IN", "OPEN", "CANCELLED"), 4);
        cases.put(filter("status", "NOT_IN", "OPEN"), 7);
        cases.put(filter("total_amount", "GT", 100), 2);
        cases.put(filter("total_amount", "GTE", "100"), 3);
        cases.put(filter("total_amount", "LT", 20), 1);
        cases.put(filter("total_amount", "LTE", 20.0), 2);
        cases.put(filter("total_amount", "BETWEEN", 20, 50), 4);
        cases.put(filter("status", "CONTAINS", "omp"), 5);
        cases.put(filter("status", "STARTS_WITH", "can"), 2);
        cases.put(filter("status", "IS_NULL"), 0);
        cases.put(filter("status", "IS_NOT_NULL"), 9);
        cases.put(filter("order_date", "EQ", "2024-01-15"), 1);
        cases.put(filter("order_date", "RELATIVE_DATE", "LAST_7_DAYS"), 2);
        cases.put(filter("order_date", "RELATIVE_DATE", "LAST_30_DAYS"), 2);
        cases.put(filter("order_date", "RELATIVE_DATE", "LAST_12_MONTHS"), 3);
        cases.put(filter("id", "IN", 1, 2, 99), 2);
        cases.put(filter("full_name", "EQ", "Globex"), 4);
        cases.forEach((filter, count) -> {
            JsonNode result = query(admin, q(ds, List.of(), List.of(ROW_COUNT), List.of(filter)));
            assertThat(result.get("rows").get(0).get(0).asInt()).as(filter.toString()).isEqualTo(count);
        });

        assertThat(detail(post(admin, "/api/query", q(ds, List.of(), List.of(ROW_COUNT),
                List.of(filter("total_amount", "EQ", "abc")))), 400)).contains("does not match the type");
        assertThat(detail(post(admin, "/api/query", q(ds, List.of(), List.of(ROW_COUNT),
                List.of(Map.of("field", "status", "operator", "LIKE", "values", List.of("x"))))), 400))
                .contains("operator");
    }

    @Test
    void injectionThroughFieldsAndValuesDoesNothing() {
        long ds = dataset("LEFT");
        JsonNode result = query(admin, q(ds, List.of(), List.of(ROW_COUNT),
                List.of(filter("status", "EQ", "x' or '1'='1"))));
        assertThat(result.get("rows").get(0).get(0).asInt()).isZero();
        assertThat(detail(post(admin, "/api/query", q(ds, List.of(dim("status\" from pg_user; --")), List.of(),
                List.of())), 400)).contains("no field");
        assertThat(post(admin, "/api/query", q(ds, List.of(dim("status")), List.of(),
                List.of(filter("status", "IN", "a'); drop table sales.customer; --"))))).hasStatus(200);
        assertThat(query(admin, q(ds, List.of(), List.of(ROW_COUNT), List.of())).get("rows").get(0).get(0).asInt())
                .isEqualTo(9);
    }

    // ---- row-level security across joins -------------------------------------------------------------------

    @Test
    void rowSecurityOfAnOuterJoinedTableCannotBeBypassed() {
        long north = regionPolicyUser(List.of("NORTH"));
        MockHttpSession analyst = sessionOf(north);
        long ds = dataset("LEFT");

        JsonNode byCustomer = query(analyst, q(ds, List.of(dim("full_name")), List.of(ROW_COUNT), List.of()));
        assertThat(rows(byCustomer)).as("Globex's orders show, Globex does not")
                .containsExactly(List.of("Acme Ltd", "5"), Arrays.list(null, "4"));
        assertThat(byCustomer.get("appliedSecurity").get("rowFilters").get(0).get("table").asString())
                .isEqualTo("sales.customer");
        assertThat(byCustomer.get("appliedSecurity").get("rowFilters").get(0).get("allowedValues").get(0).asString())
                .isEqualTo("NORTH");

        assertThat(rows(query(analyst, q(ds, List.of(dim("full_name")), List.of(ROW_COUNT),
                List.of(filter("full_name", "EQ", "Globex")))))).as("filtering cannot reach hidden rows").isEmpty();
        assertThat(rows(query(analyst, q(ds, List.of(dim("region")), List.of(), List.of())))).as("nor grouping")
                .containsExactly(List.of("NORTH"), Arrays.list((String) null));
        assertThat(rows(query(admin, q(ds, List.of(dim("full_name")), List.of(ROW_COUNT), List.of()))))
                .as("an exempt administrator sees both")
                .containsExactly(List.of("Acme Ltd", "5"), List.of("Globex", "4"));
    }

    @Test
    void rowSecurityOfTheBaseTableHoldsWhateverIsJoined() {
        MockHttpSession analyst = sessionOf(regionPolicyUser(List.of("NORTH")));
        long ds = createDataset(admin, Map.of("workspaceId", workspace, "name", unique("Customers"), "tables",
                List.of(Map.of("alias", "customer", "tableId", tableId("sales", "customer")),
                        Map.of("alias", "orders", "tableId", tableId("sales", "sales_order"),
                                "parentAlias", "customer"))));
        post(admin, "/api/datasets/" + ds + "/publish", Map.of());

        JsonNode result = query(analyst, q(ds, List.of(dim("full_name")), List.of(dim("total_amount")), List.of()));
        assertThat(rows(result)).containsExactly(List.of("Acme Ltd", "440.5"));
        assertThat(rows(query(analyst, q(ds, List.of(dim("full_name")), List.of(), List.of(
                filter("status", "EQ", "OPEN")))))).as("orders of other customers stay out of reach")
                .containsExactly(List.of("Acme Ltd"));
    }

    @Test
    void anInnerJoinedRestrictedTableRestrictsEvenWhenNoneOfItsFieldsAreUsed() {
        MockHttpSession analyst = sessionOf(regionPolicyUser(List.of("SOUTH")));
        long inner = dataset("INNER");
        long outer = dataset("LEFT");
        assertThat(rows(query(analyst, q(inner, List.of(), List.of(ROW_COUNT), List.of()))))
                .containsExactly(List.of("4"));
        assertThat(rows(query(analyst, q(outer, List.of(), List.of(ROW_COUNT), List.of()))))
                .as("an outer join never restricted the orders").containsExactly(List.of("9"));
    }

    @Test
    void aUserWithoutTheRequiredValueGetsNoRowsAndTheReason() {
        MockHttpSession nobody = sessionOf(regionPolicyUser(List.of()));
        long inner = dataset("INNER");
        JsonNode none = query(nobody, q(inner, List.of(dim("status")), List.of(ROW_COUNT), List.of()));
        assertThat(none.get("rows")).isEmpty();
        assertThat(none.get("appliedSecurity").get("noRows").asBoolean()).isTrue();
        assertThat(none.get("appliedSecurity").get("noRowsReason").asString()).contains("region")
                .contains("sales.customer");

        long outer = dataset("LEFT");
        JsonNode blank = query(nobody, q(outer, List.of(dim("full_name")), List.of(ROW_COUNT), List.of()));
        assertThat(rows(blank)).containsExactly(Arrays.list(null, "9"));
        assertThat(blank.get("warnings").toString()).contains("sales.customer");
        assertThat(platform.sql("select count(*) from bi_query_history where dataset_id = ? and status = 'NO_ROWS'")
                .param(inner).query(Long.class).single()).isEqualTo(1L);
    }

    // ---- column security -------------------------------------------------------------------------------------

    @Test
    void hiddenAndMaskedFieldsFollowTheirRules() {
        columnPolicy("sales", "customer", "full_name", "HIDE");
        columnPolicy("sales", "sales_order", "status", "MASK_LAST4");
        columnPolicy("sales", "sales_order", "total_amount", "MASK_FULL");
        MockHttpSession analyst = member("VIEWER", "ANALYST");
        long ds = dataset("LEFT");

        assertThat(detail(post(analyst, "/api/query", q(ds, List.of(dim("full_name")), List.of(), List.of())), 403))
                .isEqualTo("You do not have access to field 'full_name'");
        assertThat(detail(post(analyst, "/api/query", q(ds, List.of(), List.of(dim("total_amount")), List.of())),
                403)).contains("only be counted");

        JsonNode masked = query(analyst, q(ds, List.of(dim("status")), List.of(
                Map.of("field", "total_amount", "aggregation", "COUNT_DISTINCT")), List.of()));
        assertThat(rows(masked)).containsExactlyInAnyOrder(List.of("•••••LLED", "2"), List.of("•••••ETED", "5"),
                List.of("••••", "2"));
        assertThat(masked.get("columns").get(0).get("masked").asBoolean()).isTrue();
        assertThat(masked.get("appliedSecurity").get("maskedFields").toString()).contains("status")
                .contains("total_amount");

        JsonNode values = body(get(analyst, "/api/datasets/" + ds + "/fields/status/values"), 200);
        assertThat(values.get("masked").asBoolean()).isTrue();
        assertThat(values.get("values").toString()).doesNotContain("COMPLETED");
        assertThat(rows(query(admin, q(ds, List.of(dim("status")), List.of(), List.of()))))
                .as("masking applies to administrators too").doesNotContain(List.of("COMPLETED"));
    }

    @Test
    void aMaskedJoinKeyBlocksTheJoin() {
        columnPolicy("sales", "sales_order", "customer_id", "MASK_FULL");
        MockHttpSession analyst = member("VIEWER", "ANALYST");
        long ds = dataset("LEFT");
        assertThat(detail(post(analyst, "/api/query", q(ds, List.of(dim("region")), List.of(), List.of())), 403))
                .contains("customer_id").contains("masked");
        assertThat(rows(query(analyst, q(ds, List.of(), List.of(ROW_COUNT), List.of())))).containsExactly(
                List.of("9"));
    }

    // ---- fan-out, values, history ----------------------------------------------------------------------------

    @Test
    void fanOutIsFlagged() {
        long ds = dataset("LEFT");
        JsonNode result = query(admin, q(ds, List.of(dim("product_name")), List.of(dim("total_amount"),
                dim("quantity")), List.of()));
        assertThat(result.get("warnings")).hasSize(1);
        assertThat(result.get("warnings").get(0).asString()).contains("Total Amount").contains("overstated");
        assertThat(query(admin, q(ds, List.of(dim("status")), List.of(dim("total_amount")), List.of()))
                .get("warnings")).isEmpty();
    }

    @Test
    void distinctValuesForFilterDropdownsAreSecuredAndSearchable() {
        MockHttpSession analyst = sessionOf(regionPolicyUser(List.of("NORTH")));
        long ds = dataset("LEFT");
        JsonNode statuses = body(get(analyst, "/api/datasets/" + ds + "/fields/status/values"), 200);
        assertThat(statuses.get("values").toString()).isEqualTo("[\"CANCELLED\",\"COMPLETED\",\"OPEN\"]");
        assertThat(body(get(analyst, "/api/datasets/" + ds + "/fields/status/values?prefix=co"), 200)
                .get("values").toString()).isEqualTo("[\"COMPLETED\"]");
        assertThat(body(get(analyst, "/api/datasets/" + ds + "/fields/full_name/values"), 200)
                .get("values").toString()).isEqualTo("[\"Acme Ltd\"]");
        JsonNode limited = body(get(analyst, "/api/datasets/" + ds + "/fields/status/values?limit=1"), 200);
        assertThat(limited.get("values")).hasSize(1);
        assertThat(limited.get("truncated").asBoolean()).isTrue();
        assertThat(get(analyst, "/api/datasets/" + ds + "/fields/nope/values")).hasStatus(400);
    }

    @Test
    void executionsAreAuditedAndKeptInHistoryWithoutValues() {
        MockHttpSession analyst = member("VIEWER", "ANALYST");
        long ds = dataset("LEFT");
        query(analyst, q(ds, List.of(dim("status")), List.of(ROW_COUNT),
                List.of(filter("full_name", "EQ", "SecretValue42"))));
        assertThat(post(analyst, "/api/query", q(ds, List.of(dim("nope")), List.of(), List.of()))).hasStatus(400);

        JsonNode history = body(get(analyst, "/api/query/history?datasetId=" + ds), 200);
        assertThat(history).hasSize(2);
        assertThat(history.get(0).get("status").asString()).isEqualTo("FAILED");
        assertThat(history.get(1).get("status").asString()).isEqualTo("SUCCESS");
        assertThat(history.get(1).get("rowCount").asInt()).isZero();
        assertThat(history.get(1).get("definitionHash").asString()).hasSize(64);

        List<String> details = platform.sql("select details::text from audit_event where action = 'QUERY_EXECUTED' "
                + "and object_id = ?").param(String.valueOf(ds)).query(String.class).list();
        assertThat(details).hasSize(2);
        assertThat(String.join(" ", details)).doesNotContain("SecretValue42").contains("\"rows\": 0");
    }

    @Test
    void workspaceMembershipDecidesWhoCanQuery() {
        long draft = createDataset(admin, ordersDataset("LEFT"));
        Map<String, Object> query = q(draft, List.of(), List.of(ROW_COUNT), List.of());
        assertThat(post(member("VIEWER", "ANALYST"), "/api/query", query)).as("draft").hasStatus(404);
        assertThat(post(member(null, "ANALYST"), "/api/query", query)).as("outsider").hasStatus(404);
        assertThat(post(member("CONTRIBUTOR", "VIEWER"), "/api/query", query)).hasStatus(200);
        assertThat(post(admin, "/api/query", Map.of("dimensions", List.of(dim("status"))))).hasStatus(400);
    }

    // ---- helpers ----------------------------------------------------------------------------------------------

    private final Map<Long, String> names = new HashMap<>();

    /** A workspace viewer whose region values are {@code values}; customers are restricted by region. */
    private long regionPolicyUser(List<String> values) {
        long region = attribute("region");
        rowPolicy("sales", "customer", "region", region);
        String name = unique("rls");
        long userId = createUser(admin, name, "ANALYST");
        put(admin, "/api/workspaces/" + workspace + "/members/" + userId, Map.of("role", "VIEWER"));
        setValues(userId, region, values);
        names.put(userId, name);
        return userId;
    }

    private MockHttpSession sessionOf(long userId) {
        return login(names.get(userId), TEST_PASSWORD);
    }

    /** {@code List.of} that allows nulls. */
    private static final class Arrays {
        static List<String> list(String... values) {
            return new ArrayList<>(java.util.Arrays.asList(values));
        }
    }
}
