package com.easybi.ai.ask;

import com.easybi.dataset.DatasetApi.DatasetRequest;
import com.easybi.query.QueryDefinition;
import com.easybi.query.QueryResult;
import com.easybi.report.ReportApi.VisualSpec;
import java.util.List;

/** Request and response shapes of "Ask" (natural language to a report draft). */
public final class AskApi {

    private AskApi() {
    }

    /**
     * @param datasetId optional: ask over this dataset only
     * @param run       also run the drafted query (only over an existing dataset) and return the result
     */
    public record AskRequest(Long workspaceId, String question, Long datasetId, Boolean run) {
    }

    /**
     * An earlier turn of a conversation, given to the model as context for a follow-up question ("now by month").
     * Only the question and the query definition are sent, never result rows.
     */
    public record PriorTurn(String question, Long datasetId, QueryDefinition query) {
    }

    /**
     * An unsaved report draft. Exactly one of {@code datasetId} (an existing dataset) and {@code proposedDataset}
     * (a dataset definition to create first, ready for {@code POST /api/datasets}) is set, unless
     * {@code clarification} is: then EasyBi needs the user to choose (the tables can be joined in several ways),
     * there is no query, and {@code explanation} repeats the question. {@code query.datasetId} is null for a
     * proposed dataset. {@code result} is set only when {@code run} was asked and possible.
     */
    public record AskResponse(Long datasetId, String datasetName, DatasetRequest proposedDataset,
                              QueryDefinition query, VisualSpec visual, String title, String explanation,
                              List<String> assumptions, List<String> warnings, QueryResult result,
                              int repairRounds, Clarification clarification) {
    }

    /** A question back to the user, with the choices (each a join path in words, for example). */
    public record Clarification(String question, List<String> options) {
    }
}
