package com.easybi.ai.ask;

import com.easybi.ai.ask.CatalogRetriever.Candidate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

class AskGlossaryUnitTest {

    private static Candidate table(long id, String schema, String name) {
        return new Candidate(id, schema, name, "TABLE", null, null, "NONE", null, 1);
    }

    @Test
    void tablesOfGlossaryTermsComeFirstAndTheRestFillUp() {
        List<Candidate> pinned = List.of(table(1, "crm", "account"));
        List<Candidate> pool = List.of(table(2, "sales", "order"), table(1, "crm", "account"),
                table(3, "sales", "account"), table(4, "sales", "line"));
        assertThat(CatalogRetriever.pinnedFirst(pinned, pool, 3)).extracting(Candidate::id).containsExactly(1L, 2L, 4L);
        assertThat(CatalogRetriever.pinnedFirst(pinned, pool, 1)).extracting(Candidate::id).containsExactly(1L);
        assertThat(CatalogRetriever.pinnedFirst(List.of(), pool, 2)).extracting(Candidate::id).containsExactly(2L, 3L);
    }

    @Test
    void theGlossaryBlockIsOnlyAddedWhenTermsMatched() {
        JsonMapper json = JsonMapper.builder().build();
        assertThat(AskPrompts.glossary(List.of(), json)).isEmpty();
        String block = AskPrompts.glossary(List.of(Map.of("term", "Revenue", "definition", "Money <in>")), json);
        assertThat(block).startsWith("The glossary block").contains("<data name=\"glossary\">")
                .contains("\\u003cin\\u003e").endsWith("</data>\n\n");
    }
}
