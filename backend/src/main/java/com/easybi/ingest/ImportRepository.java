package com.easybi.ingest;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** Imported tables ({@code data_import_table}) and their loads ({@code data_import_run}). */
@Repository
public class ImportRepository {

    public enum Frequency { MANUAL, HOURLY, DAILY, WEEKLY }

    public enum Trigger { UPLOAD, MANUAL, SCHEDULED }

    public enum RunStatus { RUNNING, SUCCEEDED, FAILED }

    public record ImportTable(long id, long connectionId, String tableName, String sourceKind, String sourceName,
                              Map<String, Object> options, List<ColumnSpec> columns, Long rowCount, Long ownerId,
                              Frequency frequency, String scheduleTime, String scheduleDay,
                              OffsetDateTime nextRunAt, OffsetDateTime lastRefreshAt, RunStatus lastStatus,
                              String lastError, OffsetDateTime createdAt, OffsetDateTime updatedAt) {
    }

    public record Run(long id, long connectionId, String tableName, Trigger trigger, RunStatus status,
                      Long rowsLoaded, Long millis, String error, String startedBy, OffsetDateTime startedAt,
                      OffsetDateTime finishedAt) {
    }

    private static final String TABLE_COLUMNS = """
            id, connection_id, table_name, source_kind, source_name, options, columns, row_count, owner_id,
            schedule_frequency, schedule_time, schedule_day, next_run_at, last_refresh_at, last_status, last_error,
            created_at, updated_at""";
    private static final String RUN_COLUMNS = """
            id, connection_id, table_name, run_trigger, status, rows_loaded, millis, error, started_by, started_at,
            finished_at""";

    private final JdbcClient jdbc;
    private final JsonMapper json;

    public ImportRepository(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    // ---- tables ----------------------------------------------------------------------------------------------------

    public List<ImportTable> tables(long connectionId) {
        return jdbc.sql("select " + TABLE_COLUMNS + " from data_import_table where connection_id = ? "
                + "order by table_name").param(connectionId).query(this::mapTable).list();
    }

    public Optional<ImportTable> table(long connectionId, String tableName) {
        return jdbc.sql("select " + TABLE_COLUMNS + " from data_import_table where connection_id = ? "
                + "and table_name = ?").params(connectionId, tableName).query(this::mapTable).optional();
    }

    public Optional<ImportTable> table(long id) {
        return jdbc.sql("select " + TABLE_COLUMNS + " from data_import_table where id = ?").param(id)
                .query(this::mapTable).optional();
    }

    /** Records a successful load: creates the table row or updates its source, options and columns. */
    public void saveLoaded(long connectionId, String tableName, String sourceKind, String sourceName,
                           Map<String, Object> options, List<ColumnSpec> columns, long rows, Long ownerId) {
        jdbc.sql("""
                insert into data_import_table (connection_id, table_name, source_kind, source_name, options, columns,
                    row_count, owner_id, last_refresh_at, last_status, last_error)
                values (?, ?, ?, ?, cast(? as jsonb), cast(? as jsonb), ?, ?, now(), 'SUCCEEDED', null)
                on conflict (connection_id, table_name) do update set source_kind = excluded.source_kind,
                    source_name = excluded.source_name, options = excluded.options, columns = excluded.columns,
                    row_count = excluded.row_count, owner_id = coalesce(data_import_table.owner_id, excluded.owner_id),
                    last_refresh_at = now(), last_status = 'SUCCEEDED', last_error = null, updated_at = now()""")
                .params(connectionId, tableName, sourceKind, sourceName, json.writeValueAsString(options),
                        json.writeValueAsString(columns), rows, ownerId)
                .update();
    }

    public void refreshed(long id, long rows) {
        jdbc.sql("""
                update data_import_table set row_count = ?, last_refresh_at = now(), last_status = 'SUCCEEDED',
                    last_error = null, updated_at = now() where id = ?""").params(rows, id).update();
    }

    public void refreshFailed(long connectionId, String tableName, String error) {
        jdbc.sql("""
                update data_import_table set last_status = 'FAILED', last_error = ?, updated_at = now()
                where connection_id = ? and table_name = ?""").params(error, connectionId, tableName).update();
    }

    public void schedule(long id, Frequency frequency, String time, String day, Instant nextRunAt) {
        jdbc.sql("""
                update data_import_table set schedule_frequency = ?, schedule_time = ?, schedule_day = ?,
                    next_run_at = ?, updated_at = now() where id = ?""")
                .params(frequency.name(), time, day, offset(nextRunAt), id).update();
    }

    public void deleteTable(long id) {
        jdbc.sql("delete from data_import_table where id = ?").param(id).update();
    }

    /**
     * Claims due scheduled tables ({@code FOR UPDATE SKIP LOCKED}, so with several instances each refresh runs
     * once) and moves each one's next run with {@code next}. Must run inside a transaction.
     */
    public List<ImportTable> claimDue(Instant now, int limit) {
        return jdbc.sql("select " + TABLE_COLUMNS + " from data_import_table where schedule_frequency <> 'MANUAL' "
                        + "and next_run_at <= ? order by next_run_at limit ? for update skip locked")
                .params(offset(now), limit).query(this::mapTable).list();
    }

    public void nextRun(long id, Instant nextRunAt) {
        jdbc.sql("update data_import_table set next_run_at = ? where id = ?").params(offset(nextRunAt), id).update();
    }

    // ---- runs ------------------------------------------------------------------------------------------------------

    /** Starts a run; empty when a load of the table is already running. */
    public Optional<Long> startRun(long connectionId, String tableName, Trigger trigger, String actor) {
        return jdbc.sql("""
                insert into data_import_run (connection_id, table_name, run_trigger, status, started_by)
                values (?, ?, ?, 'RUNNING', ?) on conflict do nothing returning id""")
                .params(connectionId, tableName, trigger.name(), actor).query(Long.class).optional();
    }

    public void finishRun(long runId, RunStatus status, Long rows, long millis, String error) {
        jdbc.sql("""
                update data_import_run set status = ?, rows_loaded = ?, millis = ?, error = ?, finished_at = now()
                where id = ?""").params(status.name(), rows, millis, error, runId).update();
    }

    public Optional<Run> run(long runId) {
        return jdbc.sql("select " + RUN_COLUMNS + " from data_import_run where id = ?").param(runId)
                .query(ImportRepository::run).optional();
    }

    public List<Run> runs(long connectionId, String tableName, int limit) {
        return jdbc.sql("select " + RUN_COLUMNS + " from data_import_run where connection_id = ? "
                        + "and (cast(? as varchar) is null or table_name = ?) order by id desc limit ?")
                .params(connectionId, tableName, tableName, limit).query(ImportRepository::run).list();
    }

    /** Runs left RUNNING by a stopped server. */
    public int failInterrupted() {
        return jdbc.sql("""
                update data_import_run set status = 'FAILED', error = 'Interrupted by a server restart',
                    finished_at = now() where status = 'RUNNING'""").update();
    }

    // ---- mapping ---------------------------------------------------------------------------------------------------

    private ImportTable mapTable(ResultSet rs, int row) throws SQLException {
        String status = rs.getString("last_status");
        return new ImportTable(rs.getLong("id"), rs.getLong("connection_id"), rs.getString("table_name"),
                rs.getString("source_kind"), rs.getString("source_name"),
                json.readValue(rs.getString("options"), new TypeReference<Map<String, Object>>() { }),
                json.readValue(rs.getString("columns"), new TypeReference<List<ColumnSpec>>() { }),
                rs.getObject("row_count", Long.class), rs.getObject("owner_id", Long.class),
                Frequency.valueOf(rs.getString("schedule_frequency")), rs.getString("schedule_time"),
                rs.getString("schedule_day"), rs.getObject("next_run_at", OffsetDateTime.class),
                rs.getObject("last_refresh_at", OffsetDateTime.class),
                status == null ? null : RunStatus.valueOf(status), rs.getString("last_error"),
                rs.getObject("created_at", OffsetDateTime.class), rs.getObject("updated_at", OffsetDateTime.class));
    }

    private static Run run(ResultSet rs, int row) throws SQLException {
        return new Run(rs.getLong("id"), rs.getLong("connection_id"), rs.getString("table_name"),
                Trigger.valueOf(rs.getString("run_trigger")), RunStatus.valueOf(rs.getString("status")),
                rs.getObject("rows_loaded", Long.class), rs.getObject("millis", Long.class), rs.getString("error"),
                rs.getString("started_by"), rs.getObject("started_at", OffsetDateTime.class),
                rs.getObject("finished_at", OffsetDateTime.class));
    }

    private static OffsetDateTime offset(Instant instant) {
        return instant == null ? null : instant.atOffset(ZoneOffset.UTC);
    }
}
