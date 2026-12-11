package com.easybi.ai.explain;

import com.easybi.ai.AiIntegrationTest;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;

class AiExplainIT extends AiIntegrationTest {

    private static final String ANSWER = """
            {"summary": "Five accounts, one row each.", "highlights": ["Every account appears once"],
             "caveats": ["Small sample"]}""";

    @Test
    void maskedValuesStayMaskedInWhatTheModelSees() {
        columnPolicy("sales", "account", "account_number", "MASK_LAST4");
        columnPolicy("sales", "account", "balance", "HIDE");
        long dataset = createDataset(admin, Map.of("workspaceId", workspace, "name", unique("Accounts"),
                "tables", List.of(Map.of("alias", "account", "tableId", tableId("sales", "account")))));
        MockHttpSession analyst = member("CONTRIBUTOR", "ANALYST");
        answer(ANSWER);

        JsonNode explained = body(post(analyst, "/api/ai/explain", Map.of("question", "Anything unusual?",
                "query", Map.of("datasetId", dataset, "dimensions", List.of(Map.of("field", "account_number")),
                        "measures", List.of(Map.of("aggregation", "COUNT"))))), 200);
        assertThat(explained.get("summary").asString()).isEqualTo("Five accounts, one row each.");
        assertThat(explained.get("highlights").get(0).asString()).isEqualTo("Every account appears once");
        assertThat(explained.get("caveats").toString()).contains("Small sample").contains("masked");
        assertThat(explained.get("rowCount").asInt()).isEqualTo(5);
        assertThat(explained.get("rowsSent").asInt()).isEqualTo(5);
        assertThat(explained.get("dataSent").asBoolean()).isTrue();

        String sent = everythingSent();
        assertThat(sent).contains("••••••••••••4444").contains("Anything unusual?")
                .doesNotContain("1111222233334444").doesNotContain("5555666677778888").doesNotContain("balance");
        assertThat(sent).contains("<data name=\"result\">").contains("\"masked\":true");
    }

    @Test
    void explainsASavedReportAsTheCaller() {
        long dataset = createDataset(admin, ordersDataset("LEFT"));
        String name = unique("Revenue report");
        long report = id(post(admin, "/api/reports", report(workspace, dataset, name, "BAR")), 201);
        MockHttpSession analyst = member("CONTRIBUTOR", "ANALYST");
        answer("```json\n{\"summary\": \"Completed orders lead.\", \"highlights\": [], \"caveats\": []}\n```");

        JsonNode explained = body(post(analyst, "/api/ai/explain", Map.of("reportId", report)), 200);
        assertThat(explained.get("summary").asString()).isEqualTo("Completed orders lead.");
        assertThat(everythingSent()).contains(name).contains("Explain this result.");

        MockHttpSession outsider = member(null, "ANALYST");
        assertThat(post(outsider, "/api/ai/explain", Map.of("reportId", report))).hasStatus(404);
    }

    @Test
    void needsExactlyOneThingToExplain() {
        MockHttpSession analyst = member("CONTRIBUTOR", "ANALYST");
        assertThat(detail(post(analyst, "/api/ai/explain", Map.of()), 400)).contains("reportId or a query");
        assertThat(detail(post(analyst, "/api/ai/explain", Map.of("reportId", 1, "query", Map.of())), 400))
                .contains("either");
    }
}
