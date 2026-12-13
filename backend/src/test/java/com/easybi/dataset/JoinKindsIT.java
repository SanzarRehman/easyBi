package com.easybi.dataset;

import static org.assertj.core.api.Assertions.assertThat;

import com.easybi.graph.GraphTestSupport;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

/**
 * FULL, CROSS and range joins end to end on PostgreSQL: storage, validation, row and column security, the size cap,
 * the publish guard and bundle export and import. Sales: 1 NORTH (EUR, January), 2 SOUTH (EUR, February), 3 EAST
 * (USD). Targets: NORTH, SOUTH, WEST. EUR rates change on 1 February (the second is open-ended).
 */
class JoinKindsIT extends GraphTestSupport {

    @Override
    protected List<String> fixtureSchemas() {
        return List.of("jkfix");
    }

    @Override
    protected String fixtureSql() {
        return """
                create schema jkfix;
                create table jkfix.sales (id int primary key, region varchar(10), sold_on date, currency varchar(3),
                    amount numeric(10, 2));
                create table jkfix.target (region varchar(10) primary key, goal numeric(10, 2));
                create table jkfix.fx_rate (currency varchar(3), valid_from date, valid_to date, rate numeric(10, 4));
                create table jkfix.scenario (name varchar(20) primary key, factor numeric(5, 2));
                create table jkfix.big (id int primary key);
                insert into jkfix.sales values (1, 'NORTH', '2026-01-10', 'EUR', 100), (2, 'SOUTH', '2026-02-10',
                    'EUR', 200), (3, 'EAST', '2026-03-10', 'USD', 300);
                insert into jkfix.target values ('NORTH', 1000), ('SOUTH', 3000), ('WEST', 2000);
                insert into jkfix.fx_rate values ('EUR', '2026-01-01', '2026-02-01', 1.1),
                    ('EUR', '2026-02-01', null, 1.2), ('USD', '2026-01-01', '2026-12-31', 1.0);
                insert into jkfix.scenario values ('Base', 1), ('Stretch', 1.5);
                insert into jkfix.big select g from generate_series(1, 1500) g;
                """;
    }

    // ---- request builders ---------------------------------------------------------------------------------------

    private Map<String, Object> base() {
        return Map.of("alias", "sales", "tableId", tableId("jkfix", "sales"));
    }

    private Map<String, Object> fullTarget() {
        return Map.of("alias", "target", "tableId", tableId("jkfix", "target"), "parentAlias", "sales",
                "joinType", "FULL", "cardinality", "MANY_TO_ONE",
                "joinColumns", List.of(Map.of("parentColumn", "region", "childColumn", "region")));
    }

    private Map<String, Object> rateJoin(String joinType, Map<String, Object> condition) {
        Map<String, Object> t = new LinkedHashMap<>();
        t.put("alias", "rate");
        t.put("tableId", tableId("jkfix", "fx_rate"));
        t.put("parentAlias", "sales");
        t.put("joinType", joinType);
        t.put("joinColumns", List.of(Map.of("parentColumn", "currency", "childColumn", "currency")));
        t.put("rangeConditions", List.of(condition));
        return t;
    }

    private static Map<String, Object> period() {
        return Map.of("parentColumn", "sold_on", "operator", "BETWEEN", "childColumn", "valid_from",
                "childEndColumn", "valid_to");
    }

    private Map<String, Object> cross(String table) {
        return Map.of("alias", "scenario", "tableId", tableId("jkfix", table), "parentAlias", "sales",
                "joinType", "CROSS");
    }

    private static Map<String, Object> field(String name, String alias, String column, String role,
                                             String aggregation) {
        return Map.of("name", name, "tableAlias", alias, "column", column, "role", role, "aggregation", aggregation);
    }

    private Map<String, Object> dataset(List<Map<String, Object>> tables, List<Map<String, Object>> fields) {
        Map<String, Object> body = new HashMap<>();
        body.put("workspaceId", workspace);
        body.put("name", unique("Joins"));
        body.put("tables", tables);
        body.put("fields", fields);
        return body;
    }

    private long published(List<Map<String, Object>> tables, List<Map<String, Object>> fields) {
        long id = createDataset(admin, dataset(tables, fields));
        assertThat(post(admin, "/api/datasets/" + id + "/publish", Map.of("acknowledgeUnverifiedJoins", true)))
                .hasStatus(204);
        return id;
    }

    private static Map<String, Object> q(long dataset, List<String> dimensions, List<String> measures) {
        Map<String, Object> q = new LinkedHashMap<>();
        q.put("datasetId", dataset);
        q.put("dimensions", dimensions.stream().map(d -> Map.of("field", d)).toList());
        q.put("measures", measures.stream().map(m -> Map.of("field", m)).toList());
        q.put("filters", List.of());
        q.put("sort", dimensions.stream().map(d -> Map.of("field", d, "direction", "ASC")).toList());
        return q;
    }

    private MockHttpSession viewer(Map<Long, List<String>> values) {
        String name = unique("jk");
        long user = createUser(admin, name, "ANALYST");
        assertThat(put(admin, "/api/workspaces/" + workspace + "/members/" + user, Map.of("role", "VIEWER")))
                .hasStatus(204);
        values.forEach((attribute, v) -> setValues(user, attribute, v));
        return login(name, TEST_PASSWORD);
    }

    private String code(MvcTestResult result, int status) {
        return body(result, status).get("errors").get(0).get("code").asString();
    }

    // ---- FULL ---------------------------------------------------------------------------------------------------

    @Test
    void fullJoinKeepsUnmatchedRowsOfBothSidesButNeverRowsOutsideEitherPolicy() {
        long ds = published(List.of(base(), fullTarget()), List.of(
                field("sale_region", "sales", "region", "DIMENSION", "NONE"),
                field("target_region", "target", "region", "DIMENSION", "NONE"),
                field("amount", "sales", "amount", "MEASURE", "SUM"),
                field("goal", "target", "goal", "MEASURE", "SUM")));
        JsonNode stored = body(get(admin, "/api/datasets/" + ds), 200).get("tables").get(1);
        assertThat(stored.get("joinType").asString()).isEqualTo("FULL");

        Map<String, Object> query = q(ds, List.of("sale_region", "target_region"), List.of("amount", "goal"));
        assertThat(rows(query(admin, query))).containsExactlyInAnyOrder(
                java.util.Arrays.asList("EAST", null, "300.0", null),
                List.of("NORTH", "NORTH", "100.0", "1000.0"),
                List.of("SOUTH", "SOUTH", "200.0", "3000.0"),
                java.util.Arrays.asList(null, "WEST", null, "2000.0"));

        long saleRegion = attribute(unique("sale_region"));
        long targetRegion = attribute(unique("target_region"));
        rowPolicy("jkfix", "sales", "region", saleRegion);
        rowPolicy("jkfix", "target", "region", targetRegion);

        // Both sides restricted: SOUTH and EAST sales and the SOUTH target stay out, matched or not; the WEST target
        // the user may see is kept although no visible sale matches it (no WHERE on the base table drops it).
        MockHttpSession both = viewer(Map.of(saleRegion, List.of("NORTH", "WEST"),
                targetRegion, List.of("NORTH", "WEST")));
        assertThat(rows(query(both, query))).containsExactlyInAnyOrder(
                List.of("NORTH", "NORTH", "100.0", "1000.0"),
                java.util.Arrays.asList(null, "WEST", null, "2000.0"));

        // Restricted to sales the target side cannot match: no target row leaks as an unmatched row.
        MockHttpSession salesOnly = viewer(Map.of(saleRegion, List.of("EAST"), targetRegion, List.of("WEST")));
        assertThat(rows(query(salesOnly, query))).containsExactlyInAnyOrder(
                java.util.Arrays.asList("EAST", null, "300.0", null),
                java.util.Arrays.asList(null, "WEST", null, "2000.0"));

        // No value for the target attribute: the target side is empty, the sales side unaffected.
        MockHttpSession noTarget = viewer(Map.of(saleRegion, List.of("SOUTH")));
        assertThat(rows(query(noTarget, query))).containsExactly(
                java.util.Arrays.asList("SOUTH", null, "200.0", null));
        assertThat(query(noTarget, q(ds, List.of(), List.of("goal"))).get("rows").get(0).get(0).isNull()).isTrue();
    }

    @Test
    void fullJoinShapesAreValidated() {
        Map<String, Object> below = Map.of("alias", "scenario", "tableId", tableId("jkfix", "scenario"),
                "parentAlias", "target", "joinType", "LEFT", "cardinality", "MANY_TO_ONE",
                "joinColumns", List.of(Map.of("parentColumn", "region", "childColumn", "name")));
        assertThat(detail(post(admin, "/api/datasets", dataset(List.of(base(), fullTarget(), below), null)), 400))
                .contains("FULL OUTER joined, so no table can join to it");
        assertThat(detail(post(admin, "/api/datasets", dataset(List.of(base(), rateJoin("FULL", period())), null)),
                400)).contains("must be INNER or LEFT");
    }

    // ---- range joins ----------------------------------------------------------------------------------------------

    @Test
    void rangeJoinPicksTheRateValidOnTheDayWithAnOpenEndedPeriodAndChecksColumns() {
        long ds = published(List.of(base(), rateJoin("LEFT", period())), List.of(
                field("id", "sales", "id", "DIMENSION", "NONE"),
                field("rate", "rate", "rate", "MEASURE", "MAX"),
                field("amount", "sales", "amount", "MEASURE", "SUM")));
        JsonNode stored = body(get(admin, "/api/datasets/" + ds), 200);
        JsonNode condition = stored.get("tables").get(1).get("rangeConditions").get(0);
        assertThat(condition.get("operator").asString()).isEqualTo("BETWEEN");
        assertThat(condition.get("childEndColumn").asString()).isEqualTo("valid_to");
        assertThat(condition.get("endInclusive").asBoolean()).isFalse();
        assertThat(stored.get("tables").get(1).get("relationship").asString()).isEqualTo("MANUAL");
        assertThat(stored.get("warnings").toString()).contains("is a range join");

        assertThat(rows(query(admin, q(ds, List.of("id"), List.of("rate"))))).containsExactly(
                List.of("1", "1.1"), List.of("2", "1.2"), List.of("3", "1.0"));
        // A measure of the parent next to one of a range-joined table is added up apart (multi-fact), so it is exact.
        JsonNode apart = query(admin, q(ds, List.of("id"), List.of("amount", "rate")));
        assertThat(apart.get("warnings")).isEmpty();
        assertThat(rows(apart)).containsExactly(List.of("1", "100.0", "1.1"), List.of("2", "200.0", "1.2"),
                List.of("3", "300.0", "1.0"));
        // Grouped by a column of the range-joined table, it may still repeat and is flagged.
        assertThat(query(admin, q(ds, List.of("rate"), List.of("amount"))).get("warnings").toString())
                .contains("'Amount' may be overstated");

        // Comparisons: sales after the start of a rate period (both EUR periods start before the February sale).
        long after = createDataset(admin, dataset(List.of(base(), rateJoin("INNER", Map.of("parentColumn",
                "sold_on", "operator", "GT", "childColumn", "valid_from"))), List.of(
                field("id", "sales", "id", "DIMENSION", "NONE"),
                field("periods", "rate", "rate", "MEASURE", "COUNT"))));
        assertThat(rows(query(admin, q(after, List.of("id"), List.of("periods"))))).containsExactly(
                List.of("1", "1"), List.of("2", "2"), List.of("3", "1"));

        // Validation: columns must exist and compare (text is not a range), BETWEEN needs an end.
        assertThat(detail(post(admin, "/api/datasets", dataset(List.of(base(), rateJoin("LEFT", Map.of(
                "parentColumn", "region", "operator", "LT", "childColumn", "currency"))), null)), 400))
                .contains("two numbers or two dates");
        assertThat(detail(post(admin, "/api/datasets", dataset(List.of(base(), rateJoin("LEFT", Map.of(
                "parentColumn", "sold_on", "operator", "BETWEEN", "childColumn", "valid_from"))), null)), 400))
                .contains("childEndColumn");
        assertThat(detail(post(admin, "/api/datasets", dataset(List.of(base(), rateJoin("LEFT", Map.of(
                "parentColumn", "sold_on", "operator", "GTE", "childColumn", "nope"))), null)), 400))
                .contains("no column");
    }

    @Test
    void rangeConditionOverAHiddenOrMaskedColumnIsRefused() {
        long ds = published(List.of(base(), rateJoin("LEFT", period())), List.of(
                field("id", "sales", "id", "DIMENSION", "NONE"),
                field("rate", "rate", "rate", "MEASURE", "MAX")));
        Map<String, Object> query = q(ds, List.of("id"), List.of("rate"));
        MockHttpSession analyst = viewer(Map.of());
        assertThat(rows(query(analyst, query))).hasSize(3);

        columnPolicy("jkfix", "fx_rate", "valid_to", "HIDE");
        assertThat(code(post(analyst, "/api/query", query), 403)).isEqualTo("JOIN_KEY_RESTRICTED");
        platform.sql("delete from column_policy").update();

        columnPolicy("jkfix", "sales", "sold_on", "MASK_FULL");
        assertThat(code(post(analyst, "/api/query", query), 403)).isEqualTo("JOIN_KEY_RESTRICTED");
        // Queries that do not need the range-joined table still run.
        assertThat(rows(query(analyst, q(ds, List.of("id"), List.of())))).hasSize(3);
    }

    // ---- CROSS ----------------------------------------------------------------------------------------------------

    @Test
    void crossJoinPairsEveryRowWithASmallTableAndKeepsItsRowSecurity() {
        long ds = published(List.of(base(), cross("scenario")), List.of(
                field("id", "sales", "id", "DIMENSION", "NONE"),
                field("scenario", "scenario", "name", "DIMENSION", "NONE"),
                field("factor", "scenario", "factor", "MEASURE", "SUM")));
        JsonNode stored = body(get(admin, "/api/datasets/" + ds), 200).get("tables").get(1);
        assertThat(stored.get("joinType").asString()).isEqualTo("CROSS");
        assertThat(stored.get("joinColumns")).isEmpty();
        Map<String, Object> rows = q(ds, List.of("id", "scenario"), List.of());
        assertThat(rows(query(admin, rows))).hasSize(6);

        long scenario = attribute(unique("scenario"));
        rowPolicy("jkfix", "scenario", "name", scenario);
        MockHttpSession user = viewer(Map.of(scenario, List.of("Base")));
        assertThat(rows(query(user, rows))).containsExactly(List.of("1", "Base"), List.of("2", "Base"),
                List.of("3", "Base"));
        // Not needed by the query, the restricted crossed table still applies (no values: nothing at all).
        MockHttpSession none = viewer(Map.of());
        assertThat(query(none, q(ds, List.of("id"), List.of())).get("rows")).isEmpty();
    }

    @Test
    void crossJoinOverTheSizeCapIsRejected() {
        assertThat(detail(post(admin, "/api/datasets", dataset(List.of(base(), cross("big")), null)), 400))
                .contains("at most 1000 rows").contains("easybi.dataset.cross-join-max-rows");
        Map<String, Object> withColumns = new HashMap<>(cross("scenario"));
        withColumns.put("joinColumns", List.of(Map.of("parentColumn", "region", "childColumn", "name")));
        assertThat(detail(post(admin, "/api/datasets", dataset(List.of(base(), withColumns), null)), 400))
                .contains("takes no joinColumns");
    }

    // ---- publish guard --------------------------------------------------------------------------------------------

    @Test
    void rangeAndCrossJoinsNeedAReviewerAndCannotBeEditedIntoAPublishedDataset() {
        MockHttpSession developer = member("ADMIN", "BI_DEVELOPER");
        long ranged = createDataset(developer, dataset(List.of(base(), rateJoin("LEFT", period())), null));
        JsonNode refused = body(post(developer, "/api/datasets/" + ranged + "/publish", Map.of()), 409);
        assertThat(refused.get("unverifiedJoins").get(0).get("kind").asString()).isEqualTo("RANGE");
        assertThat(refused.get("unverifiedJoins").get(0).get("conditions").toString()).contains("BETWEEN");
        assertThat(post(developer, "/api/datasets/" + ranged + "/publish",
                Map.of("acknowledgeUnverifiedJoins", true))).hasStatus(403);

        // Publishing one table, then editing a range or CROSS join in, would skip the guard.
        String name = unique("Sales");
        long single = createDataset(developer, Map.of("workspaceId", workspace, "name", name,
                "tables", List.of(base())));
        assertThat(post(developer, "/api/datasets/" + single + "/publish", Map.of())).hasStatus(204);
        JsonNode edit = body(put(developer, "/api/datasets/" + single, Map.of("workspaceId", workspace, "name", name,
                "tables", List.of(base(), rateJoin("LEFT", period())))), 409);
        assertThat(edit.get("unverifiedJoins").get(0).get("kind").asString()).isEqualTo("RANGE");
        assertThat(body(put(developer, "/api/datasets/" + single, Map.of("workspaceId", workspace, "name", name,
                "tables", List.of(base(), cross("scenario")))), 409).get("unverifiedJoins").get(0).get("kind")
                .asString()).isEqualTo("CROSS");
        assertThat(body(get(developer, "/api/datasets/" + single), 200).get("tables")).hasSize(1);

        // A reviewer acknowledges; nothing is recorded in the relationship registry for a range join.
        MockHttpSession steward = member("ADMIN", "DATA_STEWARD");
        assertThat(post(steward, "/api/datasets/" + ranged + "/publish",
                Map.of("acknowledgeUnverifiedJoins", true))).hasStatus(204);
        assertThat(between("jkfix", "sales", "jkfix", "fx_rate"))
                .noneMatch(r -> "HUMAN_DEFINED".equals(r.get("method").asString()));
        // Changing the range condition of the published dataset is a new unverified join.
        JsonNode current = body(get(admin, "/api/datasets/" + ranged), 200);
        assertThat(body(put(developer, "/api/datasets/" + ranged, Map.of("workspaceId", workspace,
                "name", current.get("name").asString(), "tables", List.of(base(), rateJoin("LEFT", Map.of(
                        "parentColumn", "sold_on", "operator", "GTE", "childColumn", "valid_from"))))), 409)
                .get("unverifiedJoins")).hasSize(1);
    }

    // ---- bundles --------------------------------------------------------------------------------------------------

    @Test
    void bundlesCarryJoinTypesAndRangeConditions() {
        createDataset(admin, dataset(List.of(base(), fullTarget(), rateJoin("LEFT", period()), cross("scenario")),
                null));
        String wsKey = platform.sql("select key from workspace where id = ?").param(workspace).query(String.class)
                .single();
        MvcTestResult export = mvc.get().uri("/api/metadata/bundle/export?workspaces=" + wsKey
                + "&sections=WORKSPACES,DATASETS").session(admin).exchange();
        assertThat(export).hasStatusOk();
        String file = new String(export.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
        JsonNode tables = json.readTree(file).get("datasets").get(0).get("tables");
        assertThat(tables.get(1).get("joinType").asString()).isEqualTo("FULL");
        assertThat(tables.get(1).has("rangeConditions")).isFalse();
        assertThat(tables.get(2).get("rangeConditions").get(0).get("childEndColumn").asString())
                .isEqualTo("valid_to");
        assertThat(tables.get(3).get("joinType").asString()).isEqualTo("CROSS");

        String copyKey = unique("jkcopy");
        byte[] copy = file.replace("\"" + wsKey, "\"" + copyKey).replace("\"name\" : \""
                + platform.sql("select name from workspace where id = ?").param(workspace).query(String.class)
                .single() + "\"", "\"name\" : \"" + unique("Copy") + "\"").getBytes(StandardCharsets.UTF_8);
        MvcTestResult applied = mvc.post().uri("/api/metadata/bundle/import?mode=APPLY").multipart()
                .file(new MockMultipartFile("file", "bundle.json", "application/octet-stream", copy))
                .session(admin).with(csrf()).exchange();
        assertThat(body(applied, 200).get("counts").get("error").asInt()).isZero();
        long copied = platform.sql("select d.id from bi_dataset d join workspace w on w.id = d.workspace_id "
                + "where w.key = ?").param(copyKey).query(Long.class).single();
        JsonNode copiedTables = body(get(admin, "/api/datasets/" + copied), 200).get("tables");
        assertThat(copiedTables.get(1).get("joinType").asString()).isEqualTo("FULL");
        assertThat(copiedTables.get(2).get("rangeConditions").get(0).get("parentColumn").asString())
                .isEqualTo("sold_on");
        assertThat(copiedTables.get(3).get("joinType").asString()).isEqualTo("CROSS");
    }
}
