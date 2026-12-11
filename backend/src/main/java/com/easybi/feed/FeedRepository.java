package com.easybi.feed;

import com.easybi.feed.FeedApi.FeedItem;
import com.easybi.feed.FeedApi.FeedType;
import com.easybi.feed.FeedApi.Metric;
import com.easybi.feed.FeedApi.NewItem;
import com.easybi.feed.FeedApi.Severity;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

/** Storage of feed items. Every query is scoped to one user. */
@Repository
public class FeedRepository {

    private final JdbcClient jdbc;
    private final JsonMapper json;

    public FeedRepository(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    /** Adds the item unless one with the same dedupe key exists; returns the new id, or empty for a duplicate. */
    public Optional<Long> insert(NewItem item, OffsetDateTime createdAt) {
        return jdbc.sql("""
                        insert into feed_item (user_id, type, title, body, severity, report_id, dashboard_id,
                                               routine_id, metric, ai_generated, dedupe_key, created_at)
                        values (?, ?, ?, ?, ?, ?, ?, ?, cast(? as jsonb), ?, ?, ?)
                        on conflict (user_id, dedupe_key) where dedupe_key is not null do nothing
                        returning id""")
                .params(item.userId(), item.type().name(), cap(item.title(), 300), cap(item.body(), 4000),
                        item.severity().name(), item.reportId(), item.dashboardId(), item.routineId(),
                        item.metric() == null ? null : json.writeValueAsString(item.metric()), item.aiGenerated(),
                        item.dedupeKey(), createdAt)
                .query(Long.class).optional();
    }

    public boolean exists(long userId, String dedupeKey) {
        return jdbc.sql("select exists (select 1 from feed_item where user_id = ? and dedupe_key = ?)")
                .params(userId, dedupeKey).query(Boolean.class).single();
    }

    /** Creates or replaces the item with this key (the day's briefing); a changed item becomes unread again. */
    public void upsert(NewItem item, OffsetDateTime createdAt) {
        jdbc.sql("""
                        insert into feed_item (user_id, type, title, body, severity, ai_generated, dedupe_key,
                                               created_at)
                        values (?, ?, ?, ?, ?, ?, ?, ?)
                        on conflict (user_id, dedupe_key) where dedupe_key is not null do update
                            set title = excluded.title, body = excluded.body, ai_generated = excluded.ai_generated,
                                read_at = case when feed_item.body is distinct from excluded.body then null
                                               else feed_item.read_at end""")
                .params(item.userId(), item.type().name(), cap(item.title(), 300), cap(item.body(), 4000),
                        item.severity().name(), item.aiGenerated(), item.dedupeKey(), createdAt)
                .update();
    }

    public List<FeedItem> page(long userId, Long before, int limit, boolean unreadOnly) {
        return jdbc.sql(SELECT + """
                        where user_id = :userId and (cast(:before as bigint) is null or id < :before)
                          and (not :unreadOnly or read_at is null)
                        order by id desc limit :limit""")
                .param("userId", userId).param("before", before).param("unreadOnly", unreadOnly)
                .param("limit", limit)
                .query((rs, i) -> item(rs))
                .list();
    }

    /** Items created since {@code since}, oldest first, except briefings. */
    public List<FeedItem> since(long userId, OffsetDateTime since) {
        return jdbc.sql(SELECT + """
                        where user_id = ? and created_at >= ? and type <> 'DAILY_BRIEFING' order by id""")
                .params(userId, since)
                .query((rs, i) -> item(rs))
                .list();
    }

    public Optional<FeedItem> byKey(long userId, String dedupeKey) {
        return jdbc.sql(SELECT + " where user_id = ? and dedupe_key = ?").params(userId, dedupeKey)
                .query((rs, i) -> item(rs)).optional();
    }

    public boolean markRead(long userId, long id) {
        return jdbc.sql("update feed_item set read_at = coalesce(read_at, now()) where id = ? and user_id = ?")
                .params(id, userId).update() > 0;
    }

    public int markAllRead(long userId) {
        return jdbc.sql("update feed_item set read_at = now() where user_id = ? and read_at is null")
                .param(userId).update();
    }

    public long unread(long userId) {
        return jdbc.sql("select count(*) from feed_item where user_id = ? and read_at is null")
                .param(userId).query(Long.class).single();
    }

    public int deleteOlderThan(OffsetDateTime cutoff) {
        return jdbc.sql("delete from feed_item where created_at < ?").param(cutoff).update();
    }

    private static final String SELECT = """
            select id, type, title, body, severity, report_id, dashboard_id, routine_id, metric::text as metric,
                   ai_generated, created_at, read_at is not null as read
            from feed_item
            """;

    private FeedItem item(ResultSet rs) throws SQLException {
        String metric = rs.getString("metric");
        return new FeedItem(rs.getLong("id"), FeedType.valueOf(rs.getString("type")), rs.getString("title"),
                rs.getString("body"), Severity.valueOf(rs.getString("severity")),
                rs.getObject("report_id", Long.class), rs.getObject("dashboard_id", Long.class),
                rs.getObject("routine_id", Long.class), metric == null ? null : json.readValue(metric, Metric.class),
                rs.getBoolean("ai_generated"), rs.getObject("created_at", OffsetDateTime.class),
                rs.getBoolean("read"));
    }

    private static String cap(String text, int max) {
        return text == null || text.length() <= max ? text : text.substring(0, max - 1) + "…";
    }
}
