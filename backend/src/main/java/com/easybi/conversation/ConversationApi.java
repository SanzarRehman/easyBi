package com.easybi.conversation;

import com.easybi.ai.ask.AskApi.Clarification;
import com.easybi.ai.learn.LearnApi.MessageFeedback;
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

    /**
     * A follow-up question; earlier questions and their queries are given to the assistant as context. Or, with
     * {@code clarificationId} (a clarification of this conversation) and {@code choice} (the option's index), the
     * answer to a clarification: its question is asked again with the chosen join path ({@code question} and
     * {@code datasetId} are then ignored).
     */
    public record MessageRequest(String question, Long datasetId, Boolean run, Long clarificationId,
                                 Integer choice) {

        public MessageRequest(String question, Long datasetId, Boolean run) {
            this(question, datasetId, run, null, null);
        }
    }

    /** Rename ({@code title}) and/or archive ({@code archived}); null leaves a value as it is. */
    public record UpdateRequest(String title, Boolean archived) {
    }

    /**
     * The Ask answer as stored: everything but result rows. {@code clarification} is set when Ask asked back (with
     * the id to answer it by); there is no query then.
     */
    public record StoredAnswer(Long datasetId, String datasetName, DatasetRequest proposedDataset,
                               QueryDefinition query, VisualSpec visual, String title, String explanation,
                               List<String> assumptions, List<String> warnings, int repairRounds,
                               Clarification clarification) {

        public StoredAnswer(Long datasetId, String datasetName, DatasetRequest proposedDataset, QueryDefinition query,
                            VisualSpec visual, String title, String explanation, List<String> assumptions,
                            List<String> warnings, int repairRounds) {
            this(datasetId, datasetName, proposedDataset, query, visual, title, explanation, assumptions, warnings,
                    repairRounds, null);
        }
    }

    /**
     * One message. USER messages carry {@code question}; ASSISTANT messages {@code answer} (status SUCCESS) or
     * {@code error} (status FAILED). A USER message that answers a clarification also carries
     * {@code clarificationId} and {@code choice} (the option chosen, in words); its {@code question} is the question
     * asked again. {@code result} and {@code resultError} are only filled in the response that created the message,
     * when {@code run} was asked; open a stored message by running {@code answer.query} through
     * {@code POST /api/query}. {@code feedback} is the owner's rating of an ASSISTANT answer, if any.
     */
    public record MessageView(long id, MessageRole role, String question, StoredAnswer answer, MessageStatus status,
                              String error, OffsetDateTime createdAt, QueryResult result, String resultError,
                              Long clarificationId, String choice, MessageFeedback feedback) {

        public MessageView(long id, MessageRole role, String question, StoredAnswer answer, MessageStatus status,
                           String error, OffsetDateTime createdAt, QueryResult result, String resultError) {
            this(id, role, question, answer, status, error, createdAt, result, resultError, null, null, null);
        }

        MessageView withResult(QueryResult newResult, String newResultError) {
            return new MessageView(id, role, question, answer, status, error, createdAt, newResult, newResultError,
                    clarificationId, choice, feedback);
        }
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
