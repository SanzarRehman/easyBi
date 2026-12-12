package com.easybi.ai.learn;

import com.easybi.dataset.DatasetApi.DatasetRequest;
import com.easybi.query.QueryDefinition;
import java.time.OffsetDateTime;
import java.util.List;

/** Request and response shapes of learning from use: feedback on Ask's answers and verified examples. */
public final class LearnApi {

    private LearnApi() {
    }

    public enum Rating { UP, DOWN }

    /** What was wrong with an answer (DOWN only). */
    public enum Reason { WRONG_DATA, WRONG_JOIN, WRONG_FILTER, WRONG_CALCULATION, WRONG_CHART, UNCLEAR, OTHER }

    public enum FeedbackStatus { NEW, REVIEWED }

    public enum ExampleSource { FEEDBACK, MANUAL }

    public enum ExampleStatus { ACTIVE, RETIRED }

    /** A user's rating of an answer in their conversation; {@code reason} only counts with DOWN. */
    public record FeedbackRequest(Rating rating, Reason reason, String comment) {
    }

    /** The caller's own rating of one message, as conversations show it. */
    public record MessageFeedback(Rating rating, Reason reason, String comment) {
    }

    /**
     * The answer of a verified example: an existing dataset ({@code datasetId}) or a proposed one, and the query.
     * The same shape Ask answers with, without results.
     */
    public record ExampleAnswer(Long datasetId, String datasetName, DatasetRequest proposedDataset,
                                QueryDefinition query, String title, String explanation) {
    }

    /** One rating, for stewards: the question and answer as they were when rated. */
    public record FeedbackView(long id, Long messageId, Long conversationId, String username, long workspaceId,
                               String workspaceName, Rating rating, Reason reason, String comment, String question,
                               ExampleAnswer answer, FeedbackStatus status, Long exampleId, String reviewNote,
                               String reviewedBy, OffsetDateTime reviewedAt, OffsetDateTime createdAt) {
    }

    public record ReviewRequest(String note) {
    }

    /**
     * Turns a rated answer into a verified example. {@code question} rewords the question (optional);
     * {@code query} is the corrected query (optional; on the same dataset or proposed dataset); {@code note}
     * says why for other stewards.
     */
    public record PromoteRequest(String question, QueryDefinition query, String note) {
    }

    /** A verified example written by a steward: a question and its answer on a dataset of the workspace. */
    public record ExampleRequest(Long workspaceId, String question, Long datasetId, DatasetRequest proposedDataset,
                                 QueryDefinition query, String title, String note) {
    }

    /** Changes to an example; null leaves a value as it is. */
    public record ExampleUpdate(String question, QueryDefinition query, String note, ExampleStatus status) {
    }

    public record ExampleView(long id, long workspaceId, String workspaceName, String question, ExampleAnswer answer,
                              List<String> tables, boolean filterValues, String note, ExampleSource source,
                              ExampleStatus status, boolean stale, boolean embedded, int usedCount,
                              OffsetDateTime lastUsedAt, Long feedbackId, String createdBy, OffsetDateTime createdAt,
                              String updatedBy, OffsetDateTime updatedAt) {
    }
}
