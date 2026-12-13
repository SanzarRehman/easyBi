package com.easybi.subscription;

import com.easybi.subscription.SubscriptionApi.Delivery;
import com.easybi.subscription.SubscriptionApi.Frequency;
import com.easybi.subscription.SubscriptionApi.ItemType;
import com.easybi.subscription.SubscriptionApi.RunStatus;
import com.easybi.subscription.SubscriptionApi.RunView;
import com.easybi.subscription.SubscriptionApi.Trigger;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** Storage of subscriptions, their recipients and their run history. */
@Repository
public class SubscriptionRepository {

    static final int RUNS_KEPT = 100;

    /** A stored subscription; {@code itemName} and {@code workspaceId} are the item's current ones. */
    public record Row(long id, long ownerId, String ownerName, ItemType itemType, long itemId, String itemName,
                      long workspaceId, String name, Frequency frequency, LocalTime runAt, DayOfWeek dayOfWeek,
                      Integer dayOfMonth, String timezone, boolean attachExcel, boolean enabled,
                      OffsetDateTime nextRunAt, OffsetDateTime lastRunAt, RunStatus lastStatus,
                      int consecutiveFailures, OffsetDateTime createdAt, OffsetDateTime updatedAt) {

        public Instant nextAfter(Instant after) {
            return SubscriptionRules.next(frequency, runAt, dayOfWeek, dayOfMonth, ZoneId.of(timezone), after);
        }
    }

    /** The fields a request sets. */
    public record Definition(String name, ItemType itemType, long itemId, Frequency frequency, LocalTime runAt,
                             DayOfWeek dayOfWeek, Integer dayOfMonth, String timezone, boolean attachExcel,
                             boolean enabled, List<Long> recipientIds) {
    }

    /** A recipient as stored, with their current name. */
    public record RecipientRow(long userId, String username, String displayName) {
    }

    private static final String SELECT = """
            select s.id, s.owner_id, o.display_name as owner_name, s.item_type,
                   coalesce(s.report_id, s.dashboard_id) as item_id, coalesce(r.name, d.name) as item_name,
                   coalesce(r.workspace_id, d.workspace_id) as workspace_id, s.name, s.frequency, s.run_at,
                   s.day_of_week, s.day_of_month, s.timezone, s.attach_excel, s.enabled, s.next_run_at,
                   s.last_run_at, s.last_status, s.consecutive_failures, s.created_at, s.updated_at
            from subscription s
            join app_user o on o.id = s.owner_id
            left join bi_report r on r.id = s.report_id
            left join bi_dashboard d on d.id = s.dashboard_id
            """;

    private final JdbcClient jdbc;
    private final JsonMapper json;

    public SubscriptionRepository(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    public Optional<Row> find(long id) {
        return jdbc.sql(SELECT + " where s.id = ?").param(id).query((rs, i) -> row(rs)).optional();
    }

    /** Subscriptions the user owns or receives. */
    public List<Row> forUser(long userId) {
        return jdbc.sql(SELECT + """
                         where s.owner_id = :user or exists (select 1 from subscription_recipient x
                                                             where x.subscription_id = s.id and x.user_id = :user)
                        order by lower(s.name), s.id""")
                .param("user", userId).query((rs, i) -> row(rs)).list();
    }

    public long count(long ownerId) {
        return jdbc.sql("select count(*) from subscription where owner_id = ?").param(ownerId).query(Long.class)
                .single();
    }

    public List<RecipientRow> recipients(long subscriptionId) {
        return jdbc.sql("""
                        select u.id, u.username, u.display_name from subscription_recipient x
                        join app_user u on u.id = x.user_id where x.subscription_id = ? order by lower(u.username)""")
                .param(subscriptionId)
                .query((rs, i) -> new RecipientRow(rs.getLong("id"), rs.getString("username"),
                        rs.getString("display_name")))
                .list();
    }

    public long insert(long ownerId, Definition d, OffsetDateTime nextRunAt) {
        long id = jdbc.sql("""
                        insert into subscription (owner_id, item_type, report_id, dashboard_id, name, frequency, run_at,
                                                  day_of_week, day_of_month, timezone, attach_excel, enabled,
                                                  next_run_at)
                        values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) returning id""")
                .params(ownerId, d.itemType().name(), d.itemType() == ItemType.REPORT ? d.itemId() : null,
                        d.itemType() == ItemType.DASHBOARD ? d.itemId() : null, d.name(), d.frequency().name(),
                        d.runAt(), d.dayOfWeek() == null ? null : d.dayOfWeek().name(), d.dayOfMonth(), d.timezone(),
                        d.attachExcel(), d.enabled(), nextRunAt)
                .query(Long.class).single();
        replaceRecipients(id, d.recipientIds());
        return id;
    }

    /** Replaces the definition (the item stays); re-enabling forgets failures. */
    public void update(long id, Definition d, OffsetDateTime nextRunAt) {
        jdbc.sql("""
                        update subscription set name = ?, frequency = ?, run_at = ?, day_of_week = ?, day_of_month = ?,
                               timezone = ?, attach_excel = ?,
                               consecutive_failures = case when ? and not enabled then 0 else consecutive_failures end,
                               enabled = ?, next_run_at = ?, updated_at = now()
                        where id = ?""")
                .params(d.name(), d.frequency().name(), d.runAt(), d.dayOfWeek() == null ? null : d.dayOfWeek().name(),
                        d.dayOfMonth(), d.timezone(), d.attachExcel(), d.enabled(), d.enabled(), nextRunAt, id)
                .update();
        replaceRecipients(id, d.recipientIds());
    }

    public void setEnabled(long id, boolean enabled, OffsetDateTime nextRunAt) {
        jdbc.sql("""
                        update subscription set enabled = ?, next_run_at = ?,
                               consecutive_failures = case when ? then 0 else consecutive_failures end,
                               updated_at = now()
                        where id = ?""")
                .params(enabled, nextRunAt, enabled, id).update();
    }

    private void replaceRecipients(long id, List<Long> userIds) {
        jdbc.sql("delete from subscription_recipient where subscription_id = ?").param(id).update();
        for (long userId : userIds) {
            jdbc.sql("insert into subscription_recipient (subscription_id, user_id) values (?, ?)")
                    .params(id, userId).update();
        }
    }

    /** Removes one recipient; true when they were one. */
    public boolean removeRecipient(long id, long userId) {
        return jdbc.sql("delete from subscription_recipient where subscription_id = ? and user_id = ?")
                .params(id, userId).update() > 0;
    }

    public void delete(long id) {
        jdbc.sql("delete from subscription where id = ?").param(id).update();
    }

    /**
     * Claims up to {@code limit} due subscriptions: locks them (skipping rows another instance holds), moves each to
     * its next send time, and returns them. Must run in a transaction.
     */
    public List<Row> claimDue(Instant now, int limit) {
        OffsetDateTime at = OffsetDateTime.ofInstant(now, ZoneOffset.UTC);
        List<Long> ids = jdbc.sql("""
                        select id from subscription where enabled and next_run_at <= ?
                        order by next_run_at, id limit ? for update skip locked""")
                .params(at, limit).query(Long.class).list();
        List<Row> claimed = ids.stream().map(id -> find(id).orElseThrow()).toList();
        for (Row r : claimed) {
            jdbc.sql("update subscription set next_run_at = ? where id = ?")
                    .params(OffsetDateTime.ofInstant(r.nextAfter(now), ZoneOffset.UTC), r.id()).update();
        }
        return claimed;
    }

    public long insertRun(long subscriptionId, Trigger trigger, OffsetDateTime startedAt, RunStatus status,
                          int recipients, int sent, long millis, String error, List<Delivery> deliveries) {
        long id = jdbc.sql("""
                        insert into subscription_run (subscription_id, run_trigger, started_at, status, recipients, sent,
                                                      millis, error, deliveries)
                        values (?, ?, ?, ?, ?, ?, ?, ?, cast(? as jsonb)) returning id""")
                .params(subscriptionId, trigger.name(), startedAt, status.name(), recipients, sent, millis, error,
                        json.writeValueAsString(deliveries))
                .query(Long.class).single();
        jdbc.sql("""
                        delete from subscription_run where subscription_id = ? and id not in (
                            select id from subscription_run where subscription_id = ? order by id desc limit ?)""")
                .params(subscriptionId, subscriptionId, RUNS_KEPT).update();
        return id;
    }

    /** Records a run's outcome; returns the consecutive failure count after it. */
    public int recordOutcome(long id, OffsetDateTime at, RunStatus status) {
        return jdbc.sql("""
                        update subscription set last_run_at = ?, last_status = ?,
                               consecutive_failures = case when ? = 'FAILED' then consecutive_failures + 1 else 0 end
                        where id = ? returning consecutive_failures""")
                .params(at, status.name(), status.name(), id).query(Integer.class).single();
    }

    public RunView run(long runId) {
        return jdbc.sql(RUN_SELECT + " where id = ?").param(runId).query((rs, i) -> run(rs)).single();
    }

    public List<RunView> runs(long subscriptionId, int limit) {
        return jdbc.sql(RUN_SELECT + " where subscription_id = ? order by id desc limit ?")
                .params(subscriptionId, limit).query((rs, i) -> run(rs)).list();
    }

    private static final String RUN_SELECT = """
            select id, subscription_id, run_trigger, started_at, status, recipients, sent, millis, error,
                   deliveries::text as deliveries
            from subscription_run""";

    private RunView run(ResultSet rs) throws SQLException {
        String deliveries = rs.getString("deliveries");
        List<Delivery> list = deliveries == null ? List.of()
                : json.readValue(deliveries, new TypeReference<List<Delivery>>() { });
        return new RunView(rs.getLong("id"), rs.getLong("subscription_id"), Trigger.valueOf(rs.getString("run_trigger")),
                rs.getObject("started_at", OffsetDateTime.class), RunStatus.valueOf(rs.getString("status")),
                rs.getInt("recipients"), rs.getInt("sent"), rs.getObject("millis", Long.class), rs.getString("error"),
                list);
    }

    private static Row row(ResultSet rs) throws SQLException {
        String day = rs.getString("day_of_week");
        String status = rs.getString("last_status");
        int dom = rs.getInt("day_of_month");
        Integer dayOfMonth = rs.wasNull() ? null : dom;
        return new Row(rs.getLong("id"), rs.getLong("owner_id"), rs.getString("owner_name"),
                ItemType.valueOf(rs.getString("item_type")), rs.getLong("item_id"), rs.getString("item_name"),
                rs.getLong("workspace_id"), rs.getString("name"), Frequency.valueOf(rs.getString("frequency")),
                rs.getObject("run_at", LocalTime.class), day == null ? null : DayOfWeek.valueOf(day), dayOfMonth,
                rs.getString("timezone"), rs.getBoolean("attach_excel"), rs.getBoolean("enabled"),
                rs.getObject("next_run_at", OffsetDateTime.class), rs.getObject("last_run_at", OffsetDateTime.class),
                status == null ? null : RunStatus.valueOf(status), rs.getInt("consecutive_failures"),
                rs.getObject("created_at", OffsetDateTime.class), rs.getObject("updated_at", OffsetDateTime.class));
    }
}
