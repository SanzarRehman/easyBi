package com.easybi.glossary;

import com.easybi.SemanticTestSupport;
import com.easybi.glossary.GlossaryLookup.AskHints;
import com.easybi.graph.sync.GraphModel.Edge;
import com.easybi.graph.sync.GraphModel.Fragment;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpSession;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;

/** Kinds, metric and filter rules, term relations: checked on save, read by Ask, projected into the graph. */
class OntologyIT extends SemanticTestSupport {

    @Autowired
    private GlossaryLookup lookup;

    @Autowired
    private GlossaryGraphContributor contributor;

    private long approvedTerm(String name) {
        Map<String, Object> body = new HashMap<>();
        body.put("name", name);
        body.put("definition", "Definition of " + name);
        long id = body(post(admin, "/api/glossary/terms", body), 201).get("id").asLong();
        body(post(admin, "/api/glossary/terms/" + id + "/submit", Map.of()), 200);
        body(post(admin, "/api/glossary/terms/" + id + "/approve", Map.of()), 200);
        return id;
    }

    private static Map<String, Object> rule(String kind, Long tableId, String expression, String filter) {
        Map<String, Object> rule = new HashMap<>();
        rule.put("kind", kind);
        rule.put("tableId", tableId);
        rule.put("expression", expression);
        rule.put("filter", filter);
        return rule;
    }

    @Test
    void rulesAreCheckedAgainstTheTableAndReachAsk() {
        String suffix = unique("x").substring(2);
        long revenue = approvedTerm("Booked revenue " + suffix);
        long open = approvedTerm("Open order " + suffix);
        long order = approvedTerm("Sales order " + suffix);
        long orders = tableId("sales", "sales_order");
        String path = "/api/glossary/terms/" + revenue + "/rule";

        assertThat(detail(put(admin, path, rule("METRIC", null, "SUM([total_amount])", null)), 400))
                .contains("Choose the table");
        assertThat(detail(put(admin, path, rule("METRIC", orders, "[total_amount] * 2", null)), 400))
                .contains("aggregates rows");
        assertThat(detail(put(admin, path, rule("METRIC", orders, "SUM([nope])", null)), 400))
                .contains("sales.sales_order");
        assertThat(detail(put(admin, path, rule("METRIC", orders, "SUM([total_amount])", "[total_amount]")), 400))
                .contains("condition on each row");
        assertThat(detail(put(admin, path, rule("CONCEPT", orders, "COUNT()", null)), 400))
                .contains("Only metrics and filters");
        assertThat(put(admin, path, Map.of())).hasStatus(400);
        assertThat(put(admin, "/api/glossary/terms/999999/rule", rule("CONCEPT", null, null, null))).hasStatus(404);

        JsonNode saved = body(put(admin, path, Map.of("kind", "METRIC", "tableId", orders,
                "expression", " SUM([total_amount]) ", "filter", "[status] <> 'CANCELLED'", "unit", "EUR")), 200);
        assertThat(saved.get("table").asString()).isEqualTo("sales.sales_order");
        assertThat(saved.get("expression").asString()).isEqualTo("SUM([total_amount])");
        assertThat(countAudit("GLOSSARY_TERM_RULE_SAVED", revenue)).isEqualTo(1);
        body(put(admin, "/api/glossary/terms/" + open + "/rule", rule("FILTER", orders, "[status] = 'OPEN'", null)),
                200);
        assertThat(detail(put(admin, "/api/glossary/terms/" + open + "/rule",
                rule("FILTER", orders, "COUNT()", null)), 400)).contains("condition on each row");
        body(put(admin, "/api/glossary/terms/" + order + "/rule", rule("CONCEPT", orders, null, null)), 200);

        JsonNode ok = body(post(admin, "/api/glossary/rules/check", rule("METRIC", orders, "AVG([total_amount])",
                null)), 200);
        assertThat(ok.get("ok").asBoolean()).isTrue();
        assertThat(body(post(admin, "/api/glossary/rules/check", rule("FILTER", orders, "[nope] = 1", null)), 200)
                .get("ok").asBoolean()).isFalse();
        assertThat(body(post(admin, "/api/glossary/rules/check", rule("CONCEPT", null, null, null)), 200)
                .get("ok").asBoolean()).isTrue();

        JsonNode related = body(post(admin, "/api/glossary/terms/" + revenue + "/relations",
                Map.of("toTermId", order, "relation", "MEASURES")), 201);
        assertThat(related.get("direction").asString()).isEqualTo("OUT");
        assertThat(post(admin, "/api/glossary/terms/" + revenue + "/relations",
                Map.of("toTermId", order, "relation", "MEASURES"))).hasStatus(409);
        assertThat(post(admin, "/api/glossary/terms/" + revenue + "/relations",
                Map.of("toTermId", revenue, "relation", "IS_A"))).hasStatus(400);
        body(post(admin, "/api/glossary/terms/" + open + "/relations", Map.of("toTermId", order, "relation",
                "IS_A")), 201);
        JsonNode seen = body(get(admin, "/api/glossary/terms/" + order + "/ontology"), 200);
        assertThat(seen.get("rule").get("kind").asString()).isEqualTo("CONCEPT");
        assertThat(seen.get("relations")).extracting(r -> r.get("direction").asString() + " " + r.get("relation")
                .asString()).containsExactlyInAnyOrder("IN MEASURES", "IN IS_A");

        AskHints hints = lookup.forQuestion("booked revenue " + suffix + " of each open order " + suffix);
        assertThat(hints.tableIds()).contains(orders);
        Map<String, Object> metric = hints.promptData().stream()
                .filter(e -> e.get("term").toString().startsWith("Booked revenue")).findFirst().orElseThrow();
        assertThat(metric.get("kind")).isEqualTo("METRIC");
        assertThat(metric.get("rule")).isEqualTo(Map.of("table", "sales.sales_order", "measure",
                "SUM([total_amount])", "onlyRowsWhere", "[status] <> 'CANCELLED'", "unit", "EUR"));
        assertThat(metric.get("related")).isEqualTo(List.of("Booked revenue " + suffix + " MEASURES Sales order "
                + suffix));
        Map<String, Object> filter = hints.promptData().stream()
                .filter(e -> e.get("term").toString().startsWith("Open order")).findFirst().orElseThrow();
        assertThat(((Map<?, ?>) filter.get("rule")).get("condition")).isEqualTo("[status] = 'OPEN'");

        Fragment graph = contributor.contribute();
        String revenueUid = GlossaryGraphContributor.termUid(body(get(admin, "/api/glossary/terms/" + revenue), 200)
                .get("key").asString());
        assertThat(graph.nodes()).anyMatch(n -> n.uid().equals(revenueUid) && n.label().equals("BusinessTerm")
                && "METRIC".equals(n.properties().get("type")));
        assertThat(graph.edges()).extracting(Edge::type).contains("COMPUTED_ON", "MEASURES", "IS_A");

        MockHttpSession analyst = member("VIEWER", "ANALYST");
        assertThat(get(analyst, "/api/glossary/terms/" + revenue + "/ontology")).hasStatus(200);
        assertThat(put(analyst, path, rule("CONCEPT", null, null, null))).hasStatus(403);
        assertThat(delete(admin, "/api/glossary/relations/" + related.get("id").asLong())).hasStatus(204);
        assertThat(delete(admin, "/api/glossary/relations/" + related.get("id").asLong())).hasStatus(404);
        assertThat(delete(admin, path)).hasStatus(204);
        assertThat(delete(admin, path)).hasStatus(404);
        assertThat(body(get(admin, "/api/glossary/terms/" + revenue + "/ontology"), 200).get("rule").isNull())
                .isTrue();
    }
}
