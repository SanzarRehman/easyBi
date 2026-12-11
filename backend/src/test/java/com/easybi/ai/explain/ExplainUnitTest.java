package com.easybi.ai.explain;

import com.easybi.ai.AiProperties;
import com.easybi.ai.RepairLoop;
import com.easybi.dataset.DatasetModel.Aggregation;
import com.easybi.dataset.DatasetModel.DataKind;
import com.easybi.dataset.DatasetModel.FieldFormat;
import com.easybi.dataset.DatasetModel.FieldRole;
import com.easybi.query.QueryCompiler.AppliedRowFilter;
import com.easybi.query.QueryCompiler.AppliedSecurity;
import com.easybi.query.QueryCompiler.ResultColumn;
import com.easybi.query.QueryResult;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ExplainUnitTest {

    private final JsonMapper json = JsonMapper.builder().build();

    private ExplainService service(Boolean sendData, int maxRows) {
        AiProperties p = new AiProperties(false, null, null, null, null, null, null, null, null, null, null, null,
                null, null, null, new AiProperties.Explain(sendData, maxRows, 5));
        return new ExplainService(null, p, null, null, json);
    }

    private static QueryResult result(int rows) {
        List<List<Object>> data = new ArrayList<>();
        for (int i = 0; i < rows; i++) {
            data.add(List.of("••••••••4444-long-text", i));
        }
        return new QueryResult(1L, List.of(
                new ResultColumn("acct", "Account", FieldRole.DIMENSION, DataKind.TEXT, FieldFormat.TEXT, true,
                        "acct", null, null),
                new ResultColumn("n", "Count", FieldRole.MEASURE, DataKind.NUMBER, FieldFormat.NUMBER, false, null,
                        Aggregation.COUNT, null)),
                data, rows, true, List.of("fan-out"), new AppliedSecurity(List.of(new AppliedRowFilter("sales.account",
                "region", "region", List.of("SECRET_REGION"), 1)), List.of("acct"), false, null), null, 3, null);
    }

    @Test
    void promptHoldsCappedRowsAndSecuritySummaryButNeverAllowedValues() {
        ExplainService.Prompt prompt = service(true, 2).prompt("Revenue", "Why?", result(3));
        assertThat(prompt.rowsSent()).isEqualTo(2);
        assertThat(prompt.text()).contains("answer the user's question: Why?").contains("<data name=\"result\">")
                .contains("allowedValueCount").doesNotContain("SECRET_REGION").doesNotContain("long-text")
                .contains("\"masked\":true").contains("Revenue");
        List<String> caveats = service(true, 2).ourCaveats(result(3), 2);
        assertThat(caveats).anySatisfy(c -> assertThat(c).contains("Row-level security"))
                .anySatisfy(c -> assertThat(c).contains("masked")).anySatisfy(c -> assertThat(c).contains("cut at"))
                .anySatisfy(c -> assertThat(c).contains("first 2 of 3"));
    }

    @Test
    void withoutResultDataOnlyMetadataIsSent() {
        ExplainService.Prompt prompt = service(false, 200).prompt(null, null, result(3));
        assertThat(prompt.rowsSent()).isZero();
        assertThat(prompt.text()).contains("Explain this result.").contains("not shared").doesNotContain("4444");
        assertThat(service(false, 200).ourCaveats(result(3), 0))
                .anySatisfy(c -> assertThat(c).contains("were not shared"));
    }

    @Test
    void answersNeedASummary() {
        JsonNode ok = json.readTree("{\"summary\": \" Up 10%. \", \"highlights\": [\"a\", 3, \"\"], \"caveats\": []}");
        ExplainService.Parsed parsed = ExplainService.parse(ok);
        assertThat(parsed.summary()).isEqualTo("Up 10%.");
        assertThat(parsed.highlights()).containsExactly("a");
        assertThatThrownBy(() -> ExplainService.parse(json.readTree("{\"summary\": \"\"}")))
                .isInstanceOf(RepairLoop.Invalid.class);
    }
}
