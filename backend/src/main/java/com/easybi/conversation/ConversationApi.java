package com.easybi.conversation;

import com.easybi.dataset.DatasetApi.DatasetRequest;
import com.easybi.query.QueryDefinition;
import com.easybi.query.QueryResult;
import com.easybi.report.ReportApi.VisualSpec;
import java.time.OffsetDateTime;
import java.util.List;

/** Request and response shapes of conversations (the history of Ask). */
public final class ConversationApi {

    private ConversationApi() {
    }

    public enum MessageRole { USER, ASSISTANT }

    public enum MessageStatus { SUCCESS, FAILED }

    /**
     * Starts a conversation with its first question, asked in {@code workspaceId} (optionally over one dataset).
     * With {@code run}, the drafted query is also run and its result returned once (never stored).
     */
    public record CreateRequest(Long workspaceId, String question, Long datasetId, Boolean run) {
    }

    /** A follow-up question; earlier questions and their queries are given to the assistant as context. */
    public record MessageRequest(String question, Long datasetId, Boolean run) {
    }

    /** Rename ({@code title}) and/or archive ({@code archived}); null leaves a value as it is. */
    public record UpdateRequest(String title, Boolean archived) {
    }

    /** The Ask answer as stored: everything but result rows. */
    public record StoredAnswer(Long datasetId, String datasetName, DatasetRequest proposedDataset,
                               QueryDefinition query, VisualSpec visual, String title, String explanation,
                               List<String> assumptions, List<String> warnings, int repairRounds) {
    }

    /**
     * One message. USER messages carry {@code question}; ASSISTANT messages {@code answer} (status SUCCESS) or
     * {@code error} (status FAILED). {@code result} and {@code resultError} are only filled in the response that
     * created the message, when {@code run} was asked; open a stored message by running {@code answer.query}
     * through {@code POST /api/query}.
     */
    public record MessageView(long id, MessageRole role, String question, StoredAnswer answer, MessageStatus status,
                              String error, OffsetDateTime createdAt, QueryResult result, String resultError) {
    }

    public record ConversationSummary(long id, String title, long workspaceId, String workspaceName,
                                      int questionCount, String lastQuestion, boolean archived, boolean favorite,
                                      OffsetDateTime createdAt, OffsetDateTime updatedAt) {
    }

    public record ConversationDetail(long id, String title, boolean titleCustom, long workspaceId,
                                     String workspaceName, boolean archived, boolean favorite,
                                     OffsetDateTime createdAt, OffsetDateTime updatedAt,
                                     List<MessageView> messages) {
    }
}
