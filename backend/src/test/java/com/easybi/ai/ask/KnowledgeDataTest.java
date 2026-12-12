package com.easybi.ai.ask;

import com.easybi.knowledge.KnowledgeModel.ColumnKnowledge;
import com.easybi.knowledge.KnowledgeModel.ColumnRole;
import com.easybi.knowledge.KnowledgeModel.TableKind;
import com.easybi.knowledge.KnowledgeModel.TableKnowledge;
import com.easybi.knowledge.KnowledgeModel.ValueMeaning;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class KnowledgeDataTest {

    private static final ColumnKnowledge STATE = new ColumnKnowledge("state", "Where the order is", "AI",
            "SUGGESTED", ColumnRole.CODE, null, List.of(new ValueMeaning("o", "Open"), new ValueMeaning("c", "Closed")));

    @Test
    void columnsCarryMeaningRoleUnitAndCodes() {
        Map<String, Object> column = new LinkedHashMap<>();
        KnowledgeData.column(column, STATE, false, false);
        assertThat(column).containsEntry("role", "CODE").containsEntry("about", "Where the order is")
                .containsEntry("values", List.of("o = Open", "c = Closed"));

        Map<String, Object> amount = new LinkedHashMap<>();
        KnowledgeData.column(amount, new ColumnKnowledge("amount", "x".repeat(300), "COMMENT", "NONE",
                ColumnRole.MEASURE, "USD", List.of()), false, false);
        assertThat(amount).containsEntry("unit", "USD").doesNotContainKey("values");
        assertThat((String) amount.get("about")).hasSize(KnowledgeData.COLUMN_TEXT + 1).endsWith("…");
    }

    @Test
    void codesAreLeftOutForMaskedColumnsAndRowLimitedCallers() {
        Map<String, Object> masked = new LinkedHashMap<>();
        KnowledgeData.column(masked, STATE, true, false);
        assertThat(masked).doesNotContainKey("values").containsKey("about");
        Map<String, Object> limited = new LinkedHashMap<>();
        KnowledgeData.column(limited, STATE, false, true);
        assertThat(limited).doesNotContainKey("values");
    }

    @Test
    void technicalColumnsGetTheirRoleOnlyAndUnknownColumnsNothing() {
        Map<String, Object> column = new LinkedHashMap<>();
        KnowledgeData.column(column, new ColumnKnowledge("rev_", "Revision", "AI", "SUGGESTED",
                ColumnRole.VERSION, null, List.of()), false, false);
        assertThat(column).containsOnlyKeys("role");
        Map<String, Object> other = new LinkedHashMap<>();
        KnowledgeData.column(other, new ColumnKnowledge("x", null, null, "NONE", ColumnRole.OTHER, null,
                List.of()), false, false);
        assertThat(other).isEmpty();
        KnowledgeData.column(other, null, false, false);
        assertThat(other).isEmpty();
    }

    @Test
    void tablesCarryKindGrainEmptinessAndDraftMarker() {
        Map<String, Object> table = new LinkedHashMap<>();
        KnowledgeData.table(table, new TableKnowledge(1, "Orders", "AI", "SUGGESTED", TableKind.FACT,
                "One row per order", true, Map.of()));
        assertThat(table).containsEntry("kind", "FACT").containsEntry("grain", "One row per order")
                .containsEntry("emptyWhenProfiled", true).containsEntry("draftDescriptions", true);

        Map<String, Object> reviewed = new LinkedHashMap<>();
        KnowledgeData.table(reviewed, new TableKnowledge(1, "Orders", "AI", "APPROVED", null, null, false,
                Map.of()));
        assertThat(reviewed).isEmpty();
        KnowledgeData.table(reviewed, null);
        assertThat(reviewed).isEmpty();
    }
}
