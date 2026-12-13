package com.easybi.query;

import static org.assertj.core.api.Assertions.assertThat;

import com.easybi.graph.GraphTestSupport;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;
import tools.jackson.databind.JsonNode;

/**
 * Measures of two one-to-many tables below a shared parent ("chasm trap") against real PostgreSQL: each is added up
 * on its own and the results are combined on the dimensions, with row and column security applied in each branch.
 *
 * <pre>
 * work_order  1 NSW CLOSED   2 NSW OPEN   3 VIC CLOSED   4 QLD CLOSED   5 (no state) CLOSED
 * receivable  wo1 10 PAID, wo1 20 OPEN, wo2 5 PAID, wo3 7.5 OPEN, wo5 1 PAID
 * payable     wo1 3 LABOUR, wo1 4 PARTS, wo1 5 PARTS, wo3 2 LABOUR, wo3 6 PARTS, wo4 9 LABOUR, wo5 0.5 LABOUR
 * </pre>
 * Joined in one statement, work order 1 has 2 x 3 rows: its receivables would count 90 instead of 30 and its
 * payables 24 instead of 12.
 */
class MultiFactQueryIT extends GraphTestSupport {

    @Override
    protected List<String> fixtureSchemas() {
        return List.of("mffix");
    }

    @Override
    protected String fixtureSql() {
        return """
                create schema mffix;
                create table mffix.work_order (id int primary key, state varchar(10), status varchar(10),
                    budget numeric(10, 2));
                create table mffix.receivable (id int primary key, work_order_id int references mffix.work_order,
                    amount numeric(10, 2), status varchar(10));
                create table mffix.payable (id int primary key, work_order_id int references mffix.work_order,
                    amount numeric(10, 2), kind varchar(10));
                insert into mffix.work_order values (1, 'NSW', 'CLOSED', 100), (2, 'NSW', 'OPEN', 200),
                    (3, 'VIC', 'CLOSED', 300), (4, 'QLD', 'CLOSED', 400), (5, null, 'CLOSED', 50);
                insert into mffix.receivable values (1, 1, 10, 'PAID'), (2, 1, 20, 'OPEN'), (3, 2, 5, 'PAID'),
                    (4, 3, 7.5, 'OPEN'), (5, 5, 1, 'PAID');
                insert into mffix.payable values (1, 1, 3, 'LABOUR'), (2, 1, 4, 'PARTS'), (3, 1, 5, 'PARTS'),
                    (4, 3, 2, 'LABOUR'), (5, 3, 6, 'PARTS'), (6, 4, 9, 'LABOUR'), (7, 5, 0.5, 'LABOUR');
                """;
    }

    private static final Map<String, Object> RECEIVABLE = Map.of("field", "receivable");
    private static final Map<String, Object> PAYABLE = Map.of("field", "payable");
    private static final Map<String, Object> CLOSED = Map.of("field", "status", "operator", "EQ", "values",
            List.of("CLOSED"));

    private long dataset(String join, List<Map<String, Object>> calculated) {
        Map<String, Object> body = new HashMap<>();
        body.put("workspaceId", workspace);
        body.put("name", unique("WorkOrders"));
        body.put("tables", List.of(
                Map.of("alias", "wo", "tableId", tableId("mffix", "work_order")),
                Map.of("alias", "rec", "tableId", tableId("mffix", "receivable"), "parentAlias", "wo",
                        "joinType", join),
                Map.of("alias", "pay", "tableId", tableId("mffix", "payable"), "parentAlias", "wo",
                        "joinType", join)));
        body.put("fields", List.of(
                field("state", "wo", "state", "DIMENSION", "NONE"),
                field("status", "wo", "status", "DIMENSION", "NONE"),
                field("budget", "wo", "budget", "MEASURE", "SUM"),
                field("receivable", "rec", "amount", "MEASURE", "SUM"),
                field("receivable_status", "rec", "status", "DIMENSION", "NONE"),
                field("payable", "pay", "amount", "MEASURE", "SUM"),
                field("payable_kind", "pay", "kind", "DIMENSION", "NONE")));
        if (calculated != null) {
            body.put("calculatedFields", calculated);
        }
        long id = createDataset(admin, body);
        assertThat(post(admin, "/api/datasets/" + id + "/publish", Map.of())).hasStatus(204);
        return id;
    }

    private long dataset() {
        return dataset("LEFT", null);
    }

    private static Map<String, Object> field(String name, String alias, String column, String role,
                                             String aggregation) {
        return Map.of("name", name, "tableAlias", alias, "column", column, "role", role, "aggregation", aggregation);
    }

    private static Map<String, Object> q(long dataset, List<?> dimensions, List<?> measures, List<?> filters) {
        Map<String, Object> q = new LinkedHashMap<>();
        q.put("datasetId", dataset);
        q.put("dimensions", dimensions);
        q.put("measures", measures);
        q.put("filters", filters);
        return q;
    }

    private static Map<String, Object> byState() {
        return Map.of("field", "state");
    }

    /** Rows with numbers as plain decimals rounded to 4 places. */
    private static List<List<String>> plain(JsonNode result) {
        List<List<String>> out = new ArrayList<>();
        result.get("rows").forEach(row -> {
            List<String> cells = new ArrayList<>();
            row.forEach(cell -> cells.add(cell.isNull() ? null : cell.isNumber()
                    ? cell.decimalValue().setScale(4, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
                    : cell.asString()));
            out.add(cells);
        });
        return out;
    }

    private static List<String> row(String... cells) {
        return Arrays.asList(cells);
    }

    private MockHttpSession viewer(long attribute, List<String> values) {
        String name = unique("mf");
        long user = createUser(admin, name, "ANALYST");
        assertThat(put(admin, "/api/workspaces/" + workspace + "/members/" + user, Map.of("role", "VIEWER")))
                .hasStatus(204);
        setValues(user, attribute, values);
        return login(name, TEST_PASSWORD);
    }

    @Test
    void eachFactIsAddedUpOnItsOwnPerGroupAndEmptyStatesMatch() {
        long ds = dataset();
        JsonNode result = query(admin, q(ds, List.of(byState()), List.of(RECEIVABLE, PAYABLE,
                Map.of("aggregation", "COUNT")), List.of()));
        assertThat(plain(result)).containsExactly(
                row("NSW", "35", "12", "2"),
                row("QLD", null, "9", "1"),
                row("VIC", "7.5", "8", "1"),
                row(null, "1", "0.5", "1"));
        assertThat(result.get("warnings")).isEmpty();
        assertThat(result.get("sql").asString()).contains(" union all ");
    }

    @Test
    void aFilterOnTheParentAppliesToEveryFact() {
        long ds = dataset();
        JsonNode result = query(admin, q(ds, List.of(byState()), List.of(RECEIVABLE, PAYABLE), List.of(CLOSED)));
        assertThat(plain(result)).containsExactly(
                row("NSW", "30", "12"),
                row("QLD", null, "9"),
                row("VIC", "7.5", "8"),
                row(null, "1", "0.5"));

        JsonNode total = query(admin, q(ds, List.of(), List.of(RECEIVABLE, PAYABLE, Map.of("field", "budget")),
                List.of(CLOSED)));
        assertThat(plain(total)).as("without dimensions, one row").containsExactly(row("38.5", "29.5", "850"));
    }

    @Test
    void singleFactQueriesStayOneStatement() {
        long ds = dataset();
        JsonNode result = query(admin, q(ds, List.of(byState()), List.of(RECEIVABLE), List.of(CLOSED)));
        assertThat(plain(result)).containsExactly(row("NSW", "30"), row("QLD", null), row("VIC", "7.5"),
                row(null, "1"));
        assertThat(result.get("sql").asString()).doesNotContain("union all").startsWith("select ");

        JsonNode byKind = query(admin, q(ds, List.of(Map.of("field", "payable_kind")), List.of(Map.of("field",
                "budget")), List.of()));
        assertThat(byKind.get("sql").asString()).doesNotContain("union all");
        assertThat(byKind.get("warnings").get(0).asString()).contains("overstated");
    }

    @Test
    void aRowPolicyOnOneFactHidesItsRowsAndLeavesTheOtherAlone() {
        long attribute = attribute(unique("rec_status"));
        rowPolicy("mffix", "receivable", "status", attribute);
        MockHttpSession paidOnly = viewer(attribute, List.of("PAID"));
        long ds = dataset();
        JsonNode result = query(paidOnly, q(ds, List.of(byState()), List.of(RECEIVABLE, PAYABLE), List.of()));
        assertThat(plain(result)).containsExactly(
                row("NSW", "15", "12"),
                row("QLD", null, "9"),
                row("VIC", null, "8"),
                row(null, "1", "0.5"));
        assertThat(result.get("appliedSecurity").get("rowFilters")).hasSize(1);
    }

    @Test
    void aFilterOnOneFactRestrictsTheOtherToTheWorkOrdersItKeeps() {
        long ds = dataset();
        JsonNode result = query(admin, q(ds, List.of(byState()), List.of(RECEIVABLE, PAYABLE), List.of(
                Map.of("field", "receivable_status", "operator", "EQ", "values", List.of("PAID")))));
        assertThat(plain(result)).as("payables of the work orders with a paid receivable, each counted once")
                .containsExactly(row("NSW", "15", "12"), row(null, "1", "0.5"));
        assertThat(result.get("warnings")).isEmpty();
        assertThat(result.get("sql").asString()).contains("exists (select 1 from");

        JsonNode budgets = query(admin, q(ds, List.of(byState()), List.of(Map.of("field", "budget"), RECEIVABLE),
                List.of(Map.of("field", "receivable_status", "operator", "EQ", "values", List.of("PAID")))));
        assertThat(plain(budgets)).as("budgets of the work orders with a paid receivable, each counted once")
                .containsExactly(row("NSW", "300", "15"), row(null, "50", "1"));
    }

    @Test
    void columnRulesStillHold() {
        columnPolicy("mffix", "receivable", "status", "HIDE");
        columnPolicy("mffix", "work_order", "state", "MASK_FULL");
        MockHttpSession analyst = member("VIEWER", "ANALYST");
        long ds = dataset();
        JsonNode masked = query(analyst, q(ds, List.of(byState()), List.of(RECEIVABLE, PAYABLE), List.of()));
        assertThat(plain(masked)).as("the masked states fold into one group").containsExactly(
                row("••••", "42.5", "29"),
                row(null, "1", "0.5"));
        assertThat(body(post(analyst, "/api/query", q(ds, List.of(byState()), List.of(RECEIVABLE, PAYABLE),
                List.of(Map.of("field", "receivable_status", "operator", "EQ", "values", List.of("PAID"))))), 403)
                .get("errors").get(0).get("code").asString()).isEqualTo("FIELD_HIDDEN");
    }

    @Test
    void aFormulaMixingBothFactsUsesTheCorrectTotals() {
        long ds = dataset("LEFT", List.of(Map.of("name", "margin", "expression",
                "SUM([receivable]) - SUM([payable])")));
        JsonNode result = query(admin, q(ds, List.of(byState()), List.of(Map.of("field", "margin")),
                List.of(CLOSED)));
        assertThat(plain(result)).containsExactly(
                row("NSW", "18"),
                row("QLD", null),
                row("VIC", "-0.5"),
                row(null, "0.5"));
    }

    @Test
    void topNHavingAndPercentOfTotalWorkOnTheCombinedRows() {
        long ds = dataset();
        Map<String, Object> query = q(ds, List.of(byState()), List.of(RECEIVABLE, PAYABLE,
                Map.of("field", "receivable", "modifier", Map.of("type", "PERCENT_OF_TOTAL"))), List.of());
        query.put("having", List.of(Map.of("field", "payable__sum", "operator", "GT", "values", List.of(1))));
        query.put("topN", Map.of("field", "payable", "n", 2));
        JsonNode result = query(admin, query);
        // HAVING drops the empty state (payables 0.5) before the shares: 35 / 42.5 and 7.5 / 42.5.
        assertThat(plain(result)).containsExactly(
                row("NSW", "35", "12", "0.8235"),
                row("QLD", null, "9", null));

        Map<String, Object> others = q(ds, List.of(byState()), List.of(RECEIVABLE, PAYABLE), List.of());
        others.put("topN", Map.of("field", "receivable", "n", 1, "others", true));
        assertThat(plain(query(admin, others))).containsExactly(
                row("NSW", "35", "12"),
                row("Others", "8.5", "17.5"));
    }

    @Test
    void aStateThatOnlyOneFactHasStillShows() {
        long ds = dataset("INNER", null);
        JsonNode result = query(admin, q(ds, List.of(byState()), List.of(RECEIVABLE, PAYABLE), List.of()));
        assertThat(plain(result)).as("QLD has payables only; each fact keeps its own inner join")
                .containsExactly(
                        row("NSW", "35", "12"),
                        row("QLD", null, "9"),
                        row("VIC", "7.5", "8"),
                        row(null, "1", "0.5"));
    }
}
