package com.easybi.conversation;

import com.easybi.ai.learn.LearnApi.MessageFeedback;
import com.easybi.ai.learn.LearnApi.Rating;
import com.easybi.ai.learn.LearnApi.Reason;
import com.easybi.conversation.ConversationApi.ConversationSummary;
import com.easybi.conversation.ConversationApi.MessageRole;
import com.easybi.conversation.ConversationApi.MessageStatus;
import com.easybi.conversation.ConversationApi.MessageView;
import com.easybi.conversation.ConversationApi.StoredAnswer;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

/** Storage of conversations and their messages. Every read is scoped to the owner. */
@Repository
public class ConversationRepository {

    public record ConversationRow(long id, long ownerId, long workspaceId, String workspaceName, String title,
                                  boolean titleCustom, boolean archived, boolean favorite, OffsetDateTime createdAt,
                                  OffsetDateTime updatedAt) {
    }

    private final JdbcClient jdbc;
    private final JsonMapper json;

    public ConversationRepository(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    /** The conversation when {@code ownerId} owns it. */
    public Optional<ConversationRow> find(long ownerId, long id) {
        return jdbc.sql("""
                        select c.id, c.owner_id, c.workspace_id, w.name as workspace_name, c.title, c.title_custom,
                               c.archived_at is not null as archived, c.created_at, c.updated_at,
                               exists (select 1 from user_favorite f where f.user_id = c.owner_id
                                       and f.item_type = 'CONVERSATION' and f.item_id = c.id) as favorite
                        from conversation c left join workspace w on w.id = c.workspace_id
                        where c.id = ? and c.owner_id = ?""")
                .params(id, ownerId)
                .query((rs, i) -> new ConversationRow(rs.getLong("id"), rs.getLong("owner_id"),
                        rs.getLong("workspace_id"), rs.getString("workspace_name"), rs.getString("title"),
                        rs.getBoolean("title_custom"), rs.getBoolean("archived"), rs.getBoolean("favorite"),
                        rs.getObject("created_at", OffsetDateTime.class),
                        rs.getObject("updated_at", OffsetDateTime.class)))
                .optional();
    }

    public long insert(long ownerId, long workspaceId, String title) {
        return jdbc.sql("insert into conversation (owner_id, workspace_id, title) values (?, ?, ?) returning id")
                .params(ownerId, workspaceId, title).query(Long.class).single();
    }

    /** Serializes follow-ups to one conversation. */
    public void lock(long id) {
        jdbc.sql("select id from conversation where id = ? for update").param(id).query(Long.class).optional();
    }

    public long addMessage(long conversationId, MessageRole role, String question, StoredAnswer answer,
                           MessageStatus status, String error) {
        return addMessage(conversationId, role, question, answer, status, error, null, null);
    }

    /** As above; a USER message answering a clarification also records it and the option chosen. */
    public long addMessage(long conversationId, MessageRole role, String question, StoredAnswer answer,
                           MessageStatus status, String error, Long clarificationId, String choice) {
        long id = jdbc.sql("""
                        insert into conversation_message (conversation_id, role, question, answer, status, error,
                                                          clarification_id, choice)
                        values (?, ?, ?, cast(? as jsonb), ?, ?, ?, ?) returning id""")
                .params(conversationId, role.name(), question, answer == null ? null : json.writeValueAsString(answer),
                        status.name(), error, clarificationId, choice)
                .query(Long.class).single();
        jdbc.sql("update conversation set updated_at = now() where id = ?").param(conversationId).update();
        return id;
    }

    public List<MessageView> messages(long conversationId) {
        return jdbc.sql("""
                        select m.id, m.role, m.question, m.answer::text as answer, m.status, m.error, m.created_at,
                               m.clarification_id, m.choice, f.rating, f.reason, f.comment
                        from conversation_message m
                        join conversation c on c.id = m.conversation_id
                        left join ask_feedback f on f.message_id = m.id and f.user_id = c.owner_id
                        where m.conversation_id = ? order by m.id""")
                .param(conversationId)
                .query((rs, i) -> message(rs))
                .list();
    }

    public int messageCount(long conversationId) {
        return jdbc.sql("select count(*) from conversation_message where conversation_id = ?")
                .param(conversationId).query(Integer.class).single();
    }

    public void rename(long id, String title) {
        jdbc.sql("update conversation set title = ?, title_custom = true, updated_at = now() where id = ?")
                .params(title, id).update();
    }

    public void setArchived(long id, boolean archived) {
        jdbc.sql("update conversation set archived_at = case when ? then coalesce(archived_at, now()) end where id = ?")
                .params(archived, id).update();
    }

    public void delete(long id) {
        jdbc.sql("delete from conversation where id = ?").param(id).update();
    }

    /** Deletes conversations not touched since {@code cutoff}; returns how many. */
    public int deleteOlderThan(OffsetDateTime cutoff) {
        return jdbc.sql("delete from conversation where updated_at < ?").param(cutoff).update();
    }

    private static final String LIST_WHERE = """
            from conversation c left join workspace w on w.id = c.workspace_id
            where c.owner_id = :userId and (c.archived_at is not null) = :archived
              and (cast(:like as text) is null or c.title ilike :like
                   or exists (select 1 from conversation_message m where m.conversation_id = c.id
                              and m.question ilike :like))
            """;

    public List<ConversationSummary> list(long userId, String like, boolean archived, int page, int size) {
        return jdbc.sql("""
                        select c.id, c.title, c.workspace_id, w.name as workspace_name, c.archived_at is not null
                                   as archived, c.created_at, c.updated_at,
                               (select count(*) from conversation_message m where m.conversation_id = c.id
                                  and m.role = 'USER') as question_count,
                               (select m.question from conversation_message m where m.conversation_id = c.id
                                  and m.role = 'USER' order by m.id desc limit 1) as last_question,
                               exists (select 1 from user_favorite f where f.user_id = :userId
                                       and f.item_type = 'CONVERSATION' and f.item_id = c.id) as favorite
                        """ + LIST_WHERE + """
                        order by c.updated_at desc, c.id desc limit :size offset :offset""")
                .param("userId", userId).param("like", like).param("archived", archived).param("size", size)
                .param("offset", (long) page * size)
                .query((rs, i) -> new ConversationSummary(rs.getLong("id"), rs.getString("title"),
                        rs.getLong("workspace_id"), rs.getString("workspace_name"), rs.getInt("question_count"),
                        rs.getString("last_question"), rs.getBoolean("archived"), rs.getBoolean("favorite"),
                        rs.getObject("created_at", OffsetDateTime.class),
                        rs.getObject("updated_at", OffsetDateTime.class)))
                .list();
    }

    public long count(long userId, String like, boolean archived) {
        return jdbc.sql("select count(*) " + LIST_WHERE)
                .param("userId", userId).param("like", like).param("archived", archived)
                .query(Long.class).single();
    }

    private MessageView message(ResultSet rs) throws SQLException {
        String answer = rs.getString("answer");
        return new MessageView(rs.getLong("id"), MessageRole.valueOf(rs.getString("role")), rs.getString("question"),
                answer == null ? null : json.readValue(answer, StoredAnswer.class),
                MessageStatus.valueOf(rs.getString("status")), rs.getString("error"),
                rs.getObject("created_at", OffsetDateTime.class), null, null,
                (Long) rs.getObject("clarification_id"), rs.getString("choice"), feedback(rs));
    }

    private static MessageFeedback feedback(ResultSet rs) throws SQLException {
        String rating = rs.getString("rating");
        if (rating == null) {
            return null;
        }
        String reason = rs.getString("reason");
        return new MessageFeedback(Rating.valueOf(rating), reason == null ? null : Reason.valueOf(reason),
                rs.getString("comment"));
    }
}
