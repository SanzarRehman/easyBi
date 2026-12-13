package com.easybi.ai.ask;

import com.easybi.dataset.DatasetApi.DatasetRequest;
import com.easybi.query.QueryDefinition;
import com.easybi.query.QueryResult;
import com.easybi.report.ReportApi.VisualSpec;
import com.fasterxml.jackson.annotation.JsonIgnore;
import java.util.List;

/** Request and response shapes of "Ask" (natural language to a report draft). */
public final class AskApi {

    private AskApi() {
    }

    /**
     * @param datasetId       optional: ask over this dataset only
     * @param run             also run the drafted query (only over an existing dataset) and return the result
     * @param clarificationId answers a clarification Ask asked earlier (its {@code id}): the clarification's question
     *                        is asked again with the chosen join path; {@code question}, {@code workspaceId} and
     *                        {@code datasetId} are then taken from the clarification
     * @param choice          with {@code clarificationId}: the index of the chosen option (0-based)
     */
    public record AskRequest(Long workspaceId, String question, Long datasetId, Boolean run, Long clarificationId,
                             Integer choice) {

        public AskRequest(Long workspaceId, String question, Long datasetId, Boolean run) {
            this(workspaceId, question, datasetId, run, null, null);
        }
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
                              int repairRounds, Clarification clarification, AgentTrace agent) {

        public AskResponse(Long datasetId, String datasetName, DatasetRequest proposedDataset, QueryDefinition query,
                           VisualSpec visual, String title, String explanation, List<String> assumptions,
                           List<String> warnings, QueryResult result, int repairRounds, Clarification clarification) {
            this(datasetId, datasetName, proposedDataset, query, visual, title, explanation, assumptions, warnings,
                    result, repairRounds, clarification, null);
        }
    }

    /**
     * How the agent reached its answer (null when it did not run): each tool call in order, and what the question
     * cost. Token counts are null when the provider does not report them.
     */
    public record AgentTrace(List<AgentStep> steps, int modelCalls, Integer promptTokens, Integer completionTokens,
                             long millis, String stopReason) {
    }

    /**
     * One tool call of the agent: in which model call ({@code round}, from 1) it was made, the model's note for that
     * round, the tool, its input and the outcome in a few words. {@code tool} is FINAL for the answer itself.
     */
    public record AgentStep(int round, String note, String tool, String input, String outcome, boolean ok) {
    }

    /**
     * A question back to the user, with the choices (each a join path in words). {@code id} identifies the stored
     * clarification the user's choice refers to (null until stored). The verified paths behind the options stay on
     * the server ({@code paths}, same order as {@code options}).
     */
    public record Clarification(Long id, String question, List<String> options,
                                @JsonIgnore List<JoinChoice> paths) {

        public Clarification(String question, List<String> options, List<JoinChoice> paths) {
            this(null, question, options, paths);
        }

        Clarification withId(long newId) {
            return new Clarification(newId, question, options, paths);
        }
    }

    /**
     * Saves an Ask answer in one step: the report, and first its proposed dataset when the answer has one.
     * Exactly one of {@code datasetId} (an existing dataset) and {@code proposedDataset} is set.
     * {@code datasetName} replaces the proposal's name (blank: keep it). {@code conversationId} names the
     * conversation the answer came from: a proposal with the same join tree and fields that was already saved from
     * it (by the same user) is reused instead of created again. {@code query.datasetId} is ignored.
     */
    public record SaveRequest(Long workspaceId, Long datasetId, DatasetRequest proposedDataset, String datasetName,
                              Long conversationId, String reportName, String description, VisualSpec visual,
                              QueryDefinition query, String note) {
    }

    /**
     * EXISTING: the answer's dataset; CREATED: the proposal was saved; REUSED: an earlier save of it was used;
     * EXTENDED: the proposal was merged into an earlier save of the same dashboard build.
     */
    public enum DatasetOutcome { EXISTING, CREATED, REUSED, EXTENDED }

    public record SaveResponse(long reportId, String reportName, long datasetId, String datasetName,
                               DatasetOutcome dataset) {
    }
}
