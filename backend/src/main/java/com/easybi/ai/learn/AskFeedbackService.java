package com.easybi.ai.learn;

import com.easybi.ai.learn.LearnApi.ExampleAnswer;
import com.easybi.ai.learn.LearnApi.ExampleSource;
import com.easybi.ai.learn.LearnApi.FeedbackRequest;
import com.easybi.ai.learn.LearnApi.FeedbackStatus;
import com.easybi.ai.learn.LearnApi.FeedbackView;
import com.easybi.ai.learn.LearnApi.MessageFeedback;
import com.easybi.ai.learn.LearnApi.PromoteRequest;
import com.easybi.ai.learn.LearnApi.Rating;
import com.easybi.ai.learn.LearnApi.Reason;
import com.easybi.audit.AuditService;
import com.easybi.common.ApiException;
import com.easybi.common.PageResult;
import com.easybi.conversation.ConversationApi.StoredAnswer;
import com.easybi.identity.AppUser;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * Ratings of Ask's answers. A user rates an answer in their own conversation (one rating per answer, changeable);
 * the question and answer are copied so that stewards can review them after the conversation expires. Stewards
 * mark a rating reviewed, or turn the answer (as it was, or corrected) into a verified example.
 */
@Service
public class AskFeedbackService {

    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final AskExampleService examples;
    private final AuditService audit;

    public AskFeedbackService(JdbcClient jdbc, JsonMapper json, AskExampleService examples, AuditService audit) {
        this.jdbc = jdbc;
        this.json = json;
        this.examples = examples;
        this.audit = audit;
    }

    private record Rated(long conversationId, long workspaceId, String question, StoredAnswer answer) {
    }

    @Transactional
    public MessageFeedback rate(AppUser user, long conversationId, long messageId, FeedbackRequest request) {
        if (request == null || request.rating() == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Rate the answer UP or DOWN");
        }
        Rated rated = rated(user, conversationId, messageId);
        Reason reason = request.rating() == Rating.DOWN ? request.reason() : null;
        String comment = AskExampleService.trim(request.comment(), 1000);
        int updated = jdbc.sql("""
                        update ask_feedback set rating = :rating, reason = :reason, comment = :comment,
                               status = 'NEW', updated_at = now()
                        where message_id = :message and user_id = :user""")
                .param("rating", request.rating().name()).param("reason", reason == null ? null : reason.name())
                .param("comment", comment).param("message", messageId).param("user", user.id()).update();
        if (updated == 0) {
            jdbc.sql("""
                            insert into ask_feedback (message_id, conversation_id, user_id, workspace_id, rating, reason,
                                                      comment, question, answer)
                            values (:message, :conversation, :user, :ws, :rating, :reason, :comment, :question,
                                    cast(:answer as jsonb))""")
                    .param("message", messageId).param("conversation", rated.conversationId())
                    .param("user", user.id()).param("ws", rated.workspaceId())
                    .param("rating", request.rating().name()).param("reason", reason == null ? null : reason.name())
                    .param("comment", comment).param("question", rated.question())
                    .param("answer", json.writeValueAsString(answer(rated.answer()))).update();
        }
        audit.record(user.username(), "ASK_FEEDBACK", "CONVERSATION_MESSAGE", messageId,
                Map.of("rating", request.rating().name()));
        return new MessageFeedback(request.rating(), reason, comment);
    }

    @Transactional
    public void remove(AppUser user, long conversationId, long messageId) {
        rated(user, conversationId, messageId);
        jdbc.sql("delete from ask_feedback where message_id = ? and user_id = ? and example_id is null")
                .params(messageId, user.id()).update();
    }

    /** The answer the user rated: an ASSISTANT answer with a query in their own conversation, and its question. */
    private Rated rated(AppUser user, long conversationId, long messageId) {
        Long workspaceId = jdbc.sql("select workspace_id from conversation where id = ? and owner_id = ?")
                .params(conversationId, user.id()).query(Long.class).optional()
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Conversation not found"));
        Map<String, Object> message = jdbc.sql("""
                        select role, status, answer::text as answer from conversation_message
                        where id = ? and conversation_id = ?""")
                .params(messageId, conversationId).query().listOfRows().stream().findFirst()
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Message not found"));
        StoredAnswer answer = message.get("answer") == null ? null
                : json.readValue((String) message.get("answer"), StoredAnswer.class);
        if (!"ASSISTANT".equals(message.get("role")) || !"SUCCESS".equals(message.get("status")) || answer == null
                || answer.query() == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Only an answer with a query can be rated");
        }
        String question = jdbc.sql("""
                        select question from conversation_message
                        where conversation_id = ? and role = 'USER' and id < ? order by id desc limit 1""")
                .params(conversationId, messageId).query(String.class).optional().orElse("");
        return new Rated(conversationId, workspaceId, question, answer);
    }

    private static ExampleAnswer answer(StoredAnswer a) {
        return new ExampleAnswer(a.datasetId(), a.datasetName(), a.proposedDataset(), a.query(), a.title(),
                a.explanation());
    }

    // ---- stewards ----------------------------------------------------------------------------------------------

    public PageResult<FeedbackView> list(FeedbackStatus status, Rating rating, Long workspaceId, int page, int size) {
        int s = Math.max(1, Math.min(size, PageResult.MAX_SIZE));
        int p = Math.max(0, page);
        String where = " " + """
                 where (cast(:status as varchar) is null or f.status = :status)
                   and (cast(:rating as varchar) is null or f.rating = :rating)
                   and (cast(:ws as bigint) is null or f.workspace_id = :ws)""";
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("status", status == null ? null : status.name());
        params.put("rating", rating == null ? null : rating.name());
        params.put("ws", workspaceId);
        long total = jdbc.sql("select count(*) from ask_feedback f" + where).params(params).query(Long.class)
                .single();
        List<FeedbackView> items = jdbc.sql(SELECT + where
                        + " order by (f.status = 'NEW') desc, (f.rating = 'DOWN') desc, f.updated_at desc, f.id desc"
                        + " limit :limit offset :offset")
                .params(params).param("limit", s).param("offset", (long) p * s).query(this::view).list();
        return new PageResult<>(items, p, s, total);
    }

    public FeedbackView get(long id) {
        return jdbc.sql(SELECT + " where f.id = :id").param("id", id).query(this::view).optional()
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Feedback not found"));
    }

    @Transactional
    public FeedbackView review(AppUser user, long id, String note) {
        get(id);
        jdbc.sql("""
                        update ask_feedback set status = 'REVIEWED', review_note = coalesce(?, review_note),
                               reviewed_by = ?, reviewed_at = now() where id = ?""")
                .params(AskExampleService.trim(note, 1000), user.username(), id).update();
        audit.record(user.username(), "ASK_FEEDBACK_REVIEWED", "ASK_FEEDBACK", id, Map.of());
        return get(id);
    }

    /** The rated answer (or its corrected query) as a verified example; the rating is then reviewed. */
    @Transactional
    public FeedbackView promote(AppUser user, long id, PromoteRequest request) {
        FeedbackView feedback = get(id);
        if (feedback.exampleId() != null) {
            throw new ApiException(HttpStatus.CONFLICT, "This answer is already example #" + feedback.exampleId());
        }
        PromoteRequest r = request == null ? new PromoteRequest(null, null, null) : request;
        if (feedback.rating() == Rating.DOWN && r.query() == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "The user said this answer was wrong: send the corrected "
                    + "query to save it as an example");
        }
        ExampleAnswer a = feedback.answer();
        ExampleAnswer answer = r.query() == null ? a : new ExampleAnswer(a.datasetId(), a.datasetName(),
                a.proposedDataset(), r.query(), a.title(), a.explanation());
        String question = r.question() == null || r.question().isBlank() ? feedback.question() : r.question();
        long exampleId = examples.create(user, feedback.workspaceId(), question, answer, r.note(),
                ExampleSource.FEEDBACK);
        jdbc.sql("""
                        update ask_feedback set example_id = ?, status = 'REVIEWED', review_note = coalesce(?, review_note),
                               reviewed_by = ?, reviewed_at = now() where id = ?""")
                .params(exampleId, AskExampleService.trim(r.note(), 1000), user.username(), id).update();
        audit.record(user.username(), "ASK_FEEDBACK_PROMOTED", "ASK_FEEDBACK", id,
                Map.of("exampleId", exampleId, "corrected", r.query() != null));
        return get(id);
    }

    private static final String SELECT = """
            select f.*, f.answer::text as answer_text, u.username, w.name as workspace_name
            from ask_feedback f join app_user u on u.id = f.user_id join workspace w on w.id = f.workspace_id""";

    private FeedbackView view(ResultSet rs, int i) throws SQLException {
        String reason = rs.getString("reason");
        return new FeedbackView(rs.getLong("id"), (Long) rs.getObject("message_id"),
                (Long) rs.getObject("conversation_id"), rs.getString("username"), rs.getLong("workspace_id"),
                rs.getString("workspace_name"), Rating.valueOf(rs.getString("rating")),
                reason == null ? null : Reason.valueOf(reason), rs.getString("comment"), rs.getString("question"),
                json.readValue(rs.getString("answer_text"), ExampleAnswer.class),
                FeedbackStatus.valueOf(rs.getString("status")), (Long) rs.getObject("example_id"),
                rs.getString("review_note"), rs.getString("reviewed_by"),
                rs.getObject("reviewed_at", OffsetDateTime.class), rs.getObject("created_at", OffsetDateTime.class));
    }
}
