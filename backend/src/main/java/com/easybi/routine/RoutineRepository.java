package com.easybi.routine;

import com.easybi.routine.RoutineApi.Frequency;
import com.easybi.routine.RoutineApi.Operator;
import com.easybi.routine.RoutineApi.RunStatus;
import com.easybi.routine.RoutineApi.RunView;
import com.easybi.routine.RoutineApi.Trigger;
import java.math.BigDecimal;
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

/** Storage of routines and their run history. */
@Repository
public class RoutineRepository {

    static final int RUNS_KEPT = 100;

    /** A stored routine. {@code reportName} is the report's current name. */
    public record RoutineRow(long id, long ownerId, long reportId, String reportName, long workspaceId, String name,
                             Frequency frequency, LocalTime runAt, DayOfWeek dayOfWeek, String timezone,
                             String conditionMeasure, Operator conditionOperator, BigDecimal conditionThreshold,
                             boolean enabled, OffsetDateTime nextRunAt, OffsetDateTime lastRunAt, RunStatus lastStatus,
                             BigDecimal lastValue, int consecutiveFailures, OffsetDateTime createdAt,
                             OffsetDateTime updatedAt) {

        public ZoneId zone() {
            return ZoneId.of(timezone);
        }

        public Instant nextAfter(Instant after) {
            return RoutineRules.next(frequency, runAt, dayOfWeek, zone(), after);
        }
    }

    /** The fields a request sets. */
    public record Definition(String name, long reportId, Frequency frequency, LocalTime runAt, DayOfWeek dayOfWeek,
                             String timezone, String conditionMeasure, Operator conditionOperator,
                             BigDecimal conditionThreshold, boolean enabled) {
    }

    private static final String SELECT = """
            select x.id, x.owner_id, x.report_id, r.name as report_name, r.workspace_id, x.name, x.frequency, x.run_at,
                   x.day_of_week, x.timezone, x.condition_measure, x.condition_operator, x.condition_threshold,
                   x.enabled, x.next_run_at, x.last_run_at, x.last_status, x.last_value, x.consecutive_failures,
                   x.created_at, x.updated_at
            from routine x join bi_report r on r.id = x.report_id
            """;

    private final JdbcClient jdbc;

    public RoutineRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<RoutineRow> find(long id) {
        return jdbc.sql(SELECT + " where x.id = ?").param(id).query((rs, i) -> row(rs)).optional();
    }

    public List<RoutineRow> forOwner(long ownerId) {
        return jdbc.sql(SELECT + " where x.owner_id = ? order by lower(x.name), x.id").param(ownerId)
                .query((rs, i) -> row(rs)).list();
    }

    public long count(long ownerId) {
        return jdbc.sql("select count(*) from routine where owner_id = ?").param(ownerId).query(Long.class).single();
    }

    public long insert(long ownerId, Definition d, OffsetDateTime nextRunAt) {
        return jdbc.sql("""
                        insert into routine (owner_id, report_id, name, frequency, run_at, day_of_week, timezone,
                                             condition_measure, condition_operator, condition_threshold, enabled,
                                             next_run_at)
                        values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) returning id""")
                .params(ownerId, d.reportId(), d.name(), d.frequency().name(), d.runAt(), name(d.dayOfWeek()),
                        d.timezone(), d.conditionMeasure(), name(d.conditionOperator()), d.conditionThreshold(),
                        d.enabled(), nextRunAt)
                .query(Long.class).single();
    }

    /** Replaces the definition; a changed condition forgets the last value, re-enabling forgets failures. */
    public void update(long id, Definition d, OffsetDateTime nextRunAt) {
        jdbc.sql("""
                        update routine set report_id = ?, name = ?, frequency = ?, run_at = ?, day_of_week = ?,
                               timezone = ?,
                               last_value = case when condition_measure is distinct from ? or report_id <> ? then null
                                                 else last_value end,
                               condition_measure = ?, condition_operator = ?, condition_threshold = ?,
                               consecutive_failures = case when ? and not enabled then 0 else consecutive_failures end,
                               enabled = ?, next_run_at = ?, updated_at = now()
                        where id = ?""")
                .params(d.reportId(), d.name(), d.frequency().name(), d.runAt(), name(d.dayOfWeek()), d.timezone(),
                        d.conditionMeasure(), d.reportId(), d.conditionMeasure(), name(d.conditionOperator()),
                        d.conditionThreshold(), d.enabled(), d.enabled(), nextRunAt, id)
                .update();
    }

    public void delete(long id) {
        jdbc.sql("delete from routine where id = ?").param(id).update();
    }

    /**
     * Claims up to {@code limit} due routines: locks them (skipping rows another instance holds), moves each to its
     * next run time, and returns them. Must run in a transaction; commit releases the rows to be run.
     */
    public List<RoutineRow> claimDue(Instant now, int limit) {
        OffsetDateTime at = OffsetDateTime.ofInstant(now, ZoneOffset.UTC);
        List<Long> ids = jdbc.sql("""
                        select id from routine where enabled and next_run_at <= ?
                        order by next_run_at, id limit ? for update skip locked""")
                .params(at, limit).query(Long.class).list();
        List<RoutineRow> claimed = ids.stream().map(id -> find(id).orElseThrow()).toList();
        for (RoutineRow r : claimed) {
            jdbc.sql("update routine set next_run_at = ? where id = ?")
                    .params(OffsetDateTime.ofInstant(r.nextAfter(now), ZoneOffset.UTC), r.id()).update();
        }
        return claimed;
    }

    public long insertRun(long routineId, Trigger trigger, OffsetDateTime startedAt, RunStatus status,
                          Integer rowCount, long millis, Boolean conditionMet, BigDecimal value, String error) {
        long id = jdbc.sql("""
                        insert into routine_run (routine_id, run_trigger, started_at, status, row_count, millis,
                                                 condition_met, value, error)
                        values (?, ?, ?, ?, ?, ?, ?, ?, ?) returning id""")
                .params(routineId, trigger.name(), startedAt, status.name(), rowCount, millis, conditionMet, value,
                        error)
                .query(Long.class).single();
        jdbc.sql("""
                        delete from routine_run where routine_id = ? and id not in (
                            select id from routine_run where routine_id = ? order by id desc limit ?)""")
                .params(routineId, routineId, RUNS_KEPT).update();
        return id;
    }

    /** Records a run's outcome on the routine; returns the consecutive failure count after it. */
    public int recordOutcome(long id, OffsetDateTime at, RunStatus status, BigDecimal value) {
        return jdbc.sql("""
                        update routine set last_run_at = ?, last_status = ?,
                               last_value = case when ? = 'SUCCESS' and cast(? as numeric) is not null
                                                 then cast(? as numeric) else last_value end,
                               consecutive_failures = case when ? = 'SUCCESS' then 0 else consecutive_failures + 1 end
                        where id = ? returning consecutive_failures""")
                .params(at, status.name(), status.name(), value, value, status.name(), id)
                .query(Integer.class).single();
    }

    public void disable(long id) {
        jdbc.sql("update routine set enabled = false, updated_at = now() where id = ?").param(id).update();
    }

    public RunView run(long runId) {
        return jdbc.sql(RUN_SELECT + " where id = ?").param(runId).query((rs, i) -> run(rs)).single();
    }

    public List<RunView> runs(long routineId, int limit) {
        return jdbc.sql(RUN_SELECT + " where routine_id = ? order by id desc limit ?").params(routineId, limit)
                .query((rs, i) -> run(rs)).list();
    }

    private static final String RUN_SELECT = """
            select id, routine_id, run_trigger, started_at, status, row_count, millis, condition_met, value, error
            from routine_run""";

    private static RunView run(ResultSet rs) throws SQLException {
        return new RunView(rs.getLong("id"), rs.getLong("routine_id"), Trigger.valueOf(rs.getString("run_trigger")),
                rs.getObject("started_at", OffsetDateTime.class), RunStatus.valueOf(rs.getString("status")),
                rs.getObject("row_count", Integer.class), rs.getObject("millis", Long.class),
                rs.getObject("condition_met", Boolean.class), rs.getBigDecimal("value"), rs.getString("error"));
    }

    private static RoutineRow row(ResultSet rs) throws SQLException {
        String day = rs.getString("day_of_week");
        String operator = rs.getString("condition_operator");
        String status = rs.getString("last_status");
        return new RoutineRow(rs.getLong("id"), rs.getLong("owner_id"), rs.getLong("report_id"),
                rs.getString("report_name"), rs.getLong("workspace_id"), rs.getString("name"),
                Frequency.valueOf(rs.getString("frequency")), rs.getObject("run_at", LocalTime.class),
                day == null ? null : DayOfWeek.valueOf(day), rs.getString("timezone"),
                rs.getString("condition_measure"), operator == null ? null : Operator.valueOf(operator),
                rs.getBigDecimal("condition_threshold"), rs.getBoolean("enabled"),
                rs.getObject("next_run_at", OffsetDateTime.class), rs.getObject("last_run_at", OffsetDateTime.class),
                status == null ? null : RunStatus.valueOf(status), rs.getBigDecimal("last_value"),
                rs.getInt("consecutive_failures"), rs.getObject("created_at", OffsetDateTime.class),
                rs.getObject("updated_at", OffsetDateTime.class));
    }

    private static String name(Enum<?> value) {
        return value == null ? null : value.name();
    }
}
