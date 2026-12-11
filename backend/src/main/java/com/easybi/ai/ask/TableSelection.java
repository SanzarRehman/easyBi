package com.easybi.ai.ask;

import com.easybi.ai.AiGateway;
import com.easybi.ai.AiGateway.Feature;
import com.easybi.ai.PromptData;
import com.easybi.ai.ask.CatalogRetriever.Candidate;
import com.easybi.ai.provider.AiCompletion;
import com.easybi.ai.provider.AiPrompt;
import com.easybi.ai.provider.AiPrompt.AiMessage;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Step one of proposing a dataset from a large catalog: the model sees a compact list of candidate tables (name and
 * a one-line description, no columns) and names the few it needs. Only those tables are then described in full.
 */
@Component
class TableSelection {

    static final int MAX_DESCRIPTION = 120;
    static final Map<String, Object> SCHEMA = AskPrompts.object(Map.of(
            "tableIds", AskPrompts.array(Map.of("type", "integer"))), List.of("tableIds"));

    private final AiGateway ai;
    private final JsonMapper json;

    TableSelection(AiGateway ai, JsonMapper json) {
        this.ai = ai;
        this.json = json;
    }

    /**
     * The tables the model chose, in its order (at most {@code max}, only from the pool), or an empty list when its
     * answer could not be read (the caller then falls back to ranking by search).
     */
    List<Candidate> choose(String actor, String context, String question, List<Candidate> pool, int max) {
        String message = context + "Question: " + question + "\n\n"
                + PromptData.block("table_list", compact(pool), json);
        AiCompletion completion = ai.complete(actor, Feature.ASK, new AiPrompt(AskPrompts.selectionSystem(max),
                List.of(AiMessage.user(message)), "table_selection", SCHEMA),
                Map.of("step", "tableSelection", "listedTables", pool.size()));
        return chosen(completion.json(), pool, max);
    }

    static List<Map<String, Object>> compact(List<Candidate> pool) {
        List<Map<String, Object>> list = new ArrayList<>();
        for (Candidate c : pool) {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("tableId", c.id());
            entry.put("name", c.schema() + "." + c.name());
            String description = c.aiDescription() != null && !"REJECTED".equals(c.aiStatus()) ? c.aiDescription()
                    : c.comment();
            if (description != null && !description.isBlank()) {
                entry.put("description", oneLine(description));
            }
            list.add(entry);
        }
        return list;
    }

    static String oneLine(String text) {
        String line = text.replaceAll("\\s+", " ").trim();
        return line.length() > MAX_DESCRIPTION ? line.substring(0, MAX_DESCRIPTION - 1) + "…" : line;
    }

    static List<Candidate> chosen(JsonNode answer, List<Candidate> pool, int max) {
        if (answer == null || !answer.path("tableIds").isArray()) {
            return List.of();
        }
        Map<Long, Candidate> byId = new LinkedHashMap<>();
        pool.forEach(c -> byId.put(c.id(), c));
        Set<Candidate> chosen = new LinkedHashSet<>();
        for (JsonNode id : answer.path("tableIds")) {
            Candidate c = id.canConvertToLong() ? byId.get(id.asLong()) : null;
            if (c != null && chosen.size() < max) {
                chosen.add(c);
            }
        }
        return List.copyOf(chosen);
    }
}
