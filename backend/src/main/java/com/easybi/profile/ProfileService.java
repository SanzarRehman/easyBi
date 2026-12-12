package com.easybi.profile;

import com.easybi.audit.AuditService;
import com.easybi.common.ApiException;
import com.easybi.connection.SourceHandle;
import com.easybi.connection.SourceRegistry;
import com.easybi.dataset.CatalogLookup;
import com.easybi.dataset.CatalogLookup.TableInfo;
import com.easybi.graph.GraphScope;
import com.easybi.identity.AppUser;
import com.easybi.profile.ColumnProfiler.ColumnResult;
import com.easybi.profile.ColumnProfiler.Note;
import com.easybi.profile.ColumnProfiler.TableResult;
import com.easybi.profile.ColumnProfiler.TopValue;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * Column profiling jobs (PROF-01): one table, or every table of an in-scope schema (at most
 * {@code max-tables-per-job}), profiled in the background through the connection's read-only pool. Only tables in the
 * graph scope are profiled. One job per connection runs at a time. Profiles see every row, bypassing row policies, so
 * only data stewards, data administrators and platform administrators may start jobs or read results.
 */
@Service
public class ProfileService {

    private static final Logger log = LoggerFactory.getLogger(ProfileService.class);

    public record StartRequest(Long tableId, Long schemaId) {
    }

    public record JobView(long id, String connectionKey, Long schemaId, Long tableId, String status,
                          String triggeredBy, int totalTables, int processed, int failed, OffsetDateTime startedAt,
                          OffsetDateTime finishedAt, String lastError) {
    }

    public record ColumnProfile(String column, String dataType, long nullCount, double nullPct, Long distinctCount,
                                Long distinctEstimate, String min, String max, List<TopValue> topValues,
                                List<String> notes) {
    }

    public record TableProfile(long tableId, String schema, String table, long sampleRows, boolean sampled,
                               Long rowEstimate, int columnsTotal, int columnsProfiled, OffsetDateTime profiledAt,
                               long millis, List<ColumnProfile> columns) {
    }

    private final JdbcClient jdbc;
    private final CatalogLookup catalog;
    private final SourceRegistry sources;
    private final GraphScope scope;
    private final ColumnProfiler profiler;
    private final ProfileProperties properties;
    private final AuditService audit;
    private final Executor executor;
    private final JsonMapper json;
    private final TransactionTemplate tx;

    public ProfileService(JdbcClient jdbc, CatalogLookup catalog, SourceRegistry sources, GraphScope scope,
                          ColumnProfiler profiler, ProfileProperties properties, AuditService audit,
                          @Qualifier("applicationTaskExecutor") Executor executor, JsonMapper json,
                          TransactionTemplate tx) {
        this.jdbc = jdbc;
        this.catalog = catalog;
        this.sources = sources;
        this.scope = scope;
        this.profiler = profiler;
        this.properties = properties;
        this.audit = audit;
        this.executor = executor;
        this.json = json;
        this.tx = tx;
    }

    public long start(AppUser user, StartRequest request) {
        if (request == null || (request.tableId() == null) == (request.schemaId() == null)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Give either tableId or schemaId");
        }
        String key;
        List<Long> tables;
        if (request.tableId() != null) {
            TableInfo table = catalog.table(request.tableId())
                    .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Table not found"));
            if (!table.active()) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "The table no longer exists in the source");
            }
            if ("VIRTUAL".equals(table.objectType())) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "Custom SQL tables are not profiled; profile the "
                        + "tables their SQL reads");
            }
            requireScope(table.schema());
            key = table.sourceId();
            tables = List.of(table.id());
        } else {
            String[] schema = jdbc.sql("select name, source_id from bi_schema where id = ? and status = 'ACTIVE'")
                    .param(request.schemaId())
                    .query((rs, i) -> new String[] {rs.getString("name"), rs.getString("source_id")}).optional()
                    .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Schema not found"));
            requireScope(schema[0]);
            key = schema[1];
            tables = jdbc.sql("""
                            select id from bi_table where schema_id = ? and status = 'ACTIVE'
                              and object_type in ('TABLE', 'PARTITIONED_TABLE', 'MATERIALIZED_VIEW', 'FOREIGN_TABLE')
                            order by name limit ?""")
                    .params(request.schemaId(), properties.maxTablesPerJob()).query(Long.class).list();
        }
        long id;
        try {
            id = jdbc.sql("""
                            insert into bi_profile_job (source_id, schema_id, table_id, status, triggered_by,
                                                        total_tables)
                            values (?, ?, ?, 'RUNNING', ?, ?) returning id""")
                    .params(key, request.schemaId(), request.tableId(), user.username(), tables.size())
                    .query(Long.class).single();
        } catch (DuplicateKeyException e) {
            throw new ApiException(HttpStatus.CONFLICT, "A profiling job of this connection is already running");
        }
        audit.record(user.username(), "PROFILE_JOB_STARTED", "PROFILE_JOB", id, Map.of("connection", key,
                "tables", tables.size(), "scope", request.tableId() != null ? "TABLE:" + request.tableId()
                        : "SCHEMA:" + request.schemaId()));
        executor.execute(() -> run(id, key, tables, user.username()));
        return id;
    }

    /**
     * Profiles, now and in this thread, those of the given tables that have no profile yet: one job per connection.
     * Tables outside the profiling scope, custom SQL tables and tables of a connection already being profiled are
     * skipped. Used before describing tables, so descriptions can draw on the statistics.
     *
     * @return the number of tables profiled
     */
    public int profileMissing(String actor, List<Long> tableIds) {
        record Group(String sourceId, long schemaId) {
        }
        Map<Group, List<Long>> groups = new java.util.LinkedHashMap<>();
        for (long tableId : tableIds) {
            TableInfo table = catalog.table(tableId).orElse(null);
            if (table == null || !table.active() || !PROFILED_TYPES.contains(table.objectType())
                    || !scope.accepts(table.schema()) || stored(tableId).isPresent()) {
                continue;
            }
            long schemaId = jdbc.sql("select schema_id from bi_table where id = ?").param(tableId)
                    .query(Long.class).single();
            groups.computeIfAbsent(new Group(table.sourceId(), schemaId), k -> new ArrayList<>()).add(tableId);
        }
        int profiled = 0;
        for (Map.Entry<Group, List<Long>> e : groups.entrySet()) {
            String key = e.getKey().sourceId();
            long id;
            try {
                id = jdbc.sql("""
                                insert into bi_profile_job (source_id, schema_id, table_id, status, triggered_by,
                                                            total_tables)
                                values (?, ?, null, 'RUNNING', ?, ?) returning id""")
                        .params(key, e.getKey().schemaId(), actor, e.getValue().size()).query(Long.class).single();
            } catch (DuplicateKeyException busy) {
                log.info("Connection {} is being profiled already; describing without new profiles", key);
                continue;
            }
            audit.record(actor, "PROFILE_JOB_STARTED", "PROFILE_JOB", id, Map.of("connection", key,
                    "tables", e.getValue().size(), "scope", "BEFORE_DESCRIPTIONS"));
            run(id, key, e.getValue(), actor);
            profiled += e.getValue().size();
        }
        return profiled;
    }

    private static final Set<String> PROFILED_TYPES = Set.of("TABLE", "PARTITIONED_TABLE", "MATERIALIZED_VIEW",
            "FOREIGN_TABLE");

    private void requireScope(String schema) {
        if (!scope.accepts(schema)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Schema " + schema
                    + " is outside the profiling scope (easybi.graph.scope.schemas)");
        }
    }

    void run(long jobId, String key, List<Long> tables, String actor) {
        int processed = 0;
        int failed = 0;
        String lastError = null;
        String status = "SUCCEEDED";
        try {
            SourceHandle source = sources.forKey(key);
            for (long tableId : tables) {
                try {
                    profileTable(source, jobId, tableId);
                } catch (RuntimeException e) {
                    failed++;
                    lastError = "Table " + tableId + ": " + SourceRegistry.safeMessage(e, Map.of());
                    log.warn("Profiling table {} failed: {}", tableId, lastError);
                }
                processed++;
                jdbc.sql("update bi_profile_job set processed = ?, failed = ? where id = ?")
                        .params(processed, failed, jobId).update();
            }
            if (failed > 0 && failed == tables.size()) {
                status = "FAILED";
            }
        } catch (RuntimeException e) {
            status = "FAILED";
            lastError = SourceRegistry.safeMessage(e, Map.of());
        }
        jdbc.sql("""
                        update bi_profile_job set status = ?, finished_at = now(), processed = ?, failed = ?,
                               last_error = ?
                        where id = ?""")
                .params(status, processed, failed, truncate(lastError), jobId).update();
        audit.record(actor, "PROFILE_JOB_FINISHED", "PROFILE_JOB", jobId,
                "SUCCEEDED".equals(status) ? AuditService.Outcome.SUCCESS : AuditService.Outcome.FAILURE,
                Map.of("status", status, "processed", processed, "failed", failed));
    }

    private void profileTable(SourceHandle source, long jobId, long tableId) {
        TableInfo table = catalog.table(tableId).orElseThrow();
        Set<String> policyColumns = policyColumns(table.canonicalId());
        Instant start = Instant.now();
        TableResult result = profiler.profile(source, table.schema(), table.name(), table.columns(),
                table.rowEstimate(), policyColumns);
        long millis = Duration.between(start, Instant.now()).toMillis();
        tx.executeWithoutResult(status -> {
            jdbc.sql("delete from bi_column_profile where table_id = ?").param(tableId).update();
            jdbc.sql("""
                            insert into bi_table_profile (table_id, job_id, sample_rows, sampled, row_estimate,
                                                          columns_total, columns_profiled, millis)
                            values (?, ?, ?, ?, ?, ?, ?, ?)
                            on conflict (table_id) do update set job_id = excluded.job_id,
                                sample_rows = excluded.sample_rows, sampled = excluded.sampled,
                                row_estimate = excluded.row_estimate, columns_total = excluded.columns_total,
                                columns_profiled = excluded.columns_profiled, millis = excluded.millis,
                                profiled_at = now()""")
                    .params(tableId, jobId, result.sampleRows(), result.sampled(), table.rowEstimate(),
                            result.columnsTotal(), result.columns().size(), millis)
                    .update();
            for (ColumnResult c : result.columns()) {
                jdbc.sql("""
                                insert into bi_column_profile (table_id, column_name, data_type, null_count, null_pct,
                                                               distinct_count, distinct_estimate, min_value,
                                                               max_value, top_values, notes)
                                values (?, ?, ?, ?, ?, ?, ?, ?, ?, cast(? as jsonb), ?)""")
                        .params(tableId, c.column(), truncate(c.dataType()), c.nullCount(),
                                java.math.BigDecimal.valueOf(c.nullPct()), c.distinctCount(), c.distinctEstimate(),
                                c.min(), c.max(), c.topValues() == null ? null : json.writeValueAsString(c.topValues()),
                                c.notes().stream().map(Enum::name).toArray(String[]::new))
                        .update();
            }
        });
    }

    public TableProfile table(long tableId) {
        TableInfo table = catalog.table(tableId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Table not found"));
        return jdbc.sql("select * from bi_table_profile where table_id = ?").param(tableId)
                .query((rs, i) -> new TableProfile(tableId, table.schema(), table.name(), rs.getLong("sample_rows"),
                        rs.getBoolean("sampled"), rs.getObject("row_estimate", Long.class),
                        rs.getInt("columns_total"), rs.getInt("columns_profiled"),
                        rs.getObject("profiled_at", OffsetDateTime.class), rs.getLong("millis"),
                        columns(tableId, policyColumns(table.canonicalId()))))
                .optional()
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "This table has not been profiled yet"));
    }

    /** The stored profile of a table, if it was profiled. Values of policy-covered columns are left out. */
    public java.util.Optional<TableProfile> stored(long tableId) {
        boolean profiled = jdbc.sql("select exists (select 1 from bi_table_profile where table_id = ?)")
                .param(tableId).query(Boolean.class).single();
        return profiled ? java.util.Optional.of(table(tableId)) : java.util.Optional.empty();
    }

    private Set<String> policyColumns(String canonicalId) {
        return new HashSet<>(jdbc.sql("select column_name from column_policy where table_canonical_id = ? and enabled")
                .param(canonicalId).query(String.class).list());
    }

    /** Stored profiles; values of columns that came under a HIDE or MASK policy since profiling are left out. */
    private List<ColumnProfile> columns(long tableId, Set<String> policyColumns) {
        return jdbc.sql("""
                        select p.* from bi_column_profile p
                        left join bi_column c on c.table_id = p.table_id and c.name = p.column_name
                        where p.table_id = ? order by coalesce(c.ordinal, 100000), p.column_name""")
                .param(tableId)
                .query((rs, i) -> {
                    String column = rs.getString("column_name");
                    boolean covered = policyColumns.contains(column);
                    List<String> notes = new ArrayList<>(List.of((String[]) rs.getArray("notes").getArray()));
                    if (covered && !notes.contains(Note.POLICY.name())) {
                        notes.add(Note.POLICY.name());
                    }
                    return new ColumnProfile(column, rs.getString("data_type"), rs.getLong("null_count"),
                            rs.getBigDecimal("null_pct").doubleValue(), rs.getObject("distinct_count", Long.class),
                            rs.getObject("distinct_estimate", Long.class), covered ? null : rs.getString("min_value"),
                            covered ? null : rs.getString("max_value"),
                            covered ? null : topValues(rs.getString("top_values")), List.copyOf(notes));
                })
                .list();
    }

    private List<TopValue> topValues(String text) {
        if (text == null) {
            return null;
        }
        return json.readValue(text, json.getTypeFactory().constructCollectionType(List.class, TopValue.class));
    }

    public JobView job(long id) {
        return jdbc.sql("select * from bi_profile_job where id = ?").param(id).query(ProfileService::mapJob)
                .optional().orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Profiling job not found"));
    }

    public List<JobView> jobs(int limit) {
        return jobs(limit, null);
    }

    /**
     * The latest jobs, newest first. With {@code tableId}: only jobs that covered that table (jobs of the table
     * itself and jobs of its schema).
     */
    public List<JobView> jobs(int limit, Long tableId) {
        return jdbc.sql("""
                        select * from bi_profile_job
                        where cast(:table as bigint) is null or table_id = :table
                           or schema_id = (select schema_id from bi_table where id = :table)
                        order by id desc limit :limit""")
                .param("table", tableId).param("limit", Math.max(1, Math.min(100, limit)))
                .query(ProfileService::mapJob).list();
    }

    private static JobView mapJob(java.sql.ResultSet rs, int row) throws java.sql.SQLException {
        return new JobView(rs.getLong("id"), rs.getString("source_id"), rs.getObject("schema_id", Long.class),
                rs.getObject("table_id", Long.class), rs.getString("status"), rs.getString("triggered_by"),
                rs.getInt("total_tables"), rs.getInt("processed"), rs.getInt("failed"),
                rs.getObject("started_at", OffsetDateTime.class), rs.getObject("finished_at", OffsetDateTime.class),
                rs.getString("last_error"));
    }

    /** A restart kills running jobs; mark them failed so a new one can start. */
    @EventListener(ApplicationReadyEvent.class)
    public void failInterruptedJobs() {
        jdbc.sql("""
                update bi_profile_job set status = 'FAILED', finished_at = now(),
                       last_error = 'Interrupted by an application restart'
                where status = 'RUNNING'""").update();
    }

    private static String truncate(String value) {
        return value == null || value.length() <= 1000 ? value : value.substring(0, 1000);
    }
}
