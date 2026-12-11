package com.easybi.feed;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Followed reports and the metric snapshots taken for them. */
@Repository
public class FollowRepository {

    static final int SNAPSHOTS_KEPT = 60;

    public record FollowRow(long id, long userId, long reportId, String reportName, long workspaceId,
                            String workspaceName, OffsetDateTime createdAt, OffsetDateTime lastCheckedAt,
                            String lastError) {
    }

    private final JdbcClient jdbc;

    public FollowRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** True when a new follow was added (false: already followed). */
    public boolean add(long userId, long reportId) {
        return jdbc.sql("""
                        insert into report_follow (user_id, report_id) values (?, ?)
                        on conflict (user_id, report_id) do nothing""")
                .params(userId, reportId).update() > 0;
    }

    public boolean remove(long userId, long reportId) {
        return jdbc.sql("delete from report_follow where user_id = ? and report_id = ?")
                .params(userId, reportId).update() > 0;
    }

    public long count(long userId) {
        return jdbc.sql("select count(*) from report_follow where user_id = ?").param(userId)
                .query(Long.class).single();
    }

    public List<FollowRow> forUser(long userId) {
        return jdbc.sql("""
                        select f.id, f.user_id, f.report_id, r.name as report_name, r.workspace_id,
                               w.name as workspace_name, f.created_at, f.last_checked_at, f.last_error
                        from report_follow f
                        join bi_report r on r.id = f.report_id
                        join workspace w on w.id = r.workspace_id
                        where f.user_id = ? order by f.created_at desc, f.id desc""")
                .param(userId)
                .query((rs, i) -> new FollowRow(rs.getLong("id"), rs.getLong("user_id"), rs.getLong("report_id"),
                        rs.getString("report_name"), rs.getLong("workspace_id"), rs.getString("workspace_name"),
                        rs.getObject("created_at", OffsetDateTime.class),
                        rs.getObject("last_checked_at", OffsetDateTime.class), rs.getString("last_error")))
                .list();
    }

    /** Users who follow at least one report. */
    public List<Long> followers() {
        return jdbc.sql("select distinct user_id from report_follow order by user_id").query(Long.class).list();
    }

    public void checked(long followId, OffsetDateTime at, String error) {
        jdbc.sql("update report_follow set last_checked_at = ?, last_error = ? where id = ?")
                .params(at, error == null ? null : error.length() > 500 ? error.substring(0, 500) : error, followId)
                .update();
    }

    /** Earlier snapshot values per measure, newest first. */
    public Map<String, List<BigDecimal>> snapshots(long followId) {
        Map<String, List<BigDecimal>> byMeasure = new HashMap<>();
        jdbc.sql("select measure, value from metric_snapshot where follow_id = ? order by taken_at desc, id desc")
                .param(followId)
                .query((rs, i) -> Map.entry(rs.getString("measure"), rs.getBigDecimal("value")))
                .list()
                .forEach(e -> byMeasure.computeIfAbsent(e.getKey(), k -> new java.util.ArrayList<>()).add(e.getValue()));
        return byMeasure;
    }

    /** Stores the values and keeps the last {@value #SNAPSHOTS_KEPT} per measure. */
    public void storeSnapshots(long followId, Map<String, BigDecimal> values, OffsetDateTime at) {
        values.forEach((measure, value) -> jdbc.sql("""
                        insert into metric_snapshot (follow_id, measure, value, taken_at) values (?, ?, ?, ?)""")
                .params(followId, measure, value, at).update());
        jdbc.sql("""
                        delete from metric_snapshot where id in (
                            select id from (select id, row_number() over (partition by measure
                                                                          order by taken_at desc, id desc) as n
                                            from metric_snapshot where follow_id = ?) x
                            where n > ?)""")
                .params(followId, SNAPSHOTS_KEPT).update();
    }
}
