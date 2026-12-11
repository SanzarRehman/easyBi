package com.easybi.ingest;

import com.easybi.audit.AuditService;
import com.easybi.common.ApiException;
import com.easybi.connection.DataConnection;
import com.easybi.connector.ConnectorRegistry;
import com.easybi.connector.ImportConnector;
import com.easybi.connector.ImportConnector.SourceKind;
import com.easybi.datastore.ManagedStore;
import com.easybi.identity.AppUser;
import com.easybi.ingest.ImportApi.RunView;
import com.easybi.ingest.ImportApi.ScheduleRequest;
import com.easybi.ingest.ImportApi.ScheduleView;
import com.easybi.ingest.ImportApi.TableView;
import com.easybi.ingest.ImportRepository.ImportTable;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/** Imported tables of a connection: listing, deleting, refresh schedules and load history. */
@Service
public class ImportTables {

    private final ImportService imports;
    private final ImportRepository repository;
    private final ImportSchedules schedules;
    private final ImportRunner runner;
    private final StoreLoader loader;
    private final ConnectorRegistry types;
    private final AuditService audit;
    private final JdbcClient jdbc;

    public ImportTables(ImportService imports, ImportRepository repository, ImportSchedules schedules,
                        ImportRunner runner, StoreLoader loader, ConnectorRegistry types, AuditService audit,
                        JdbcClient jdbc) {
        this.imports = imports;
        this.repository = repository;
        this.schedules = schedules;
        this.runner = runner;
        this.loader = loader;
        this.types = types;
        this.audit = audit;
        this.jdbc = jdbc;
    }

    public List<TableView> tables(long connectionId) {
        DataConnection c = connection(connectionId);
        boolean schedulable = schedulable(c);
        return repository.tables(c.id()).stream().map(t -> view(c, t, schedulable)).toList();
    }

    public TableView table(long connectionId, String tableName) {
        DataConnection c = connection(connectionId);
        return view(c, imports.requireTable(c, tableName), schedulable(c));
    }

    /**
     * Drops an imported table. Datasets built on it block the delete (409) unless {@code force}; they then fail
     * until the table is imported again under the same name.
     */
    public void delete(AppUser user, long connectionId, String tableName, boolean force) {
        DataConnection c = imports.importConnection(connectionId, SourceKind.values());
        ImportTable table = imports.requireTable(c, tableName);
        long datasets = jdbc.sql("""
                        select count(distinct dt.dataset_id) from bi_dataset_table dt
                        join bi_table t on t.id = dt.table_id where t.canonical_id = ?""")
                .param(canonicalId(c, table.tableName())).query(Long.class).single();
        if (datasets > 0 && !force) {
            throw new ApiException(HttpStatus.CONFLICT, datasets + " dataset(s) use this table; delete them first "
                    + "or pass force=true");
        }
        loader.drop(c.key(), table.tableName());
        repository.deleteTable(table.id());
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("table", table.tableName());
        details.put("datasets", datasets);
        audit.record(user.username(), "IMPORT_TABLE_DELETED", "CONNECTION", c.id(), details);
        runner.rescan(c.key(), user.username());
    }

    public ScheduleView schedule(long connectionId, String tableName) {
        DataConnection c = connection(connectionId);
        return schedules.view(imports.requireTable(c, tableName), schedulable(c));
    }

    public ScheduleView setSchedule(AppUser user, long connectionId, String tableName, ScheduleRequest request) {
        DataConnection c = connection(connectionId);
        ImportTable table = imports.requireTable(c, tableName);
        if (!schedulable(c)) {
            throw new ApiException(HttpStatus.CONFLICT, "Only API tables can be refreshed on a schedule; upload "
                    + "files again to replace them");
        }
        ImportSchedules.Schedule schedule = schedules.validate(request);
        ScheduleView view = schedules.apply(table, schedule);
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("table", table.tableName());
        details.put("frequency", schedule.frequency().name());
        details.put("time", schedule.time());
        details.put("day", schedule.day() == null ? null : schedule.day().name());
        audit.record(user.username(), "IMPORT_SCHEDULE_CHANGED", "CONNECTION", c.id(), details);
        return view;
    }

    public List<RunView> runs(long connectionId, String tableName, int limit) {
        DataConnection c = connection(connectionId);
        return repository.runs(c.id(), tableName == null || tableName.isBlank() ? null : tableName,
                Math.clamp(limit, 1, 200)).stream().map(RunView::of).toList();
    }

    public RunView run(long connectionId, long runId) {
        DataConnection c = connection(connectionId);
        return repository.run(runId).filter(r -> r.connectionId() == c.id()).map(RunView::of)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "No such import run"));
    }

    private DataConnection connection(long connectionId) {
        return imports.anyImportConnection(connectionId, SourceKind.values());
    }

    private boolean schedulable(DataConnection c) {
        return types.find(c.type()).orElse(null) instanceof ImportConnector ic && ic.schedulable();
    }

    private TableView view(DataConnection c, ImportTable t, boolean schedulable) {
        String canonical = canonicalId(c, t.tableName());
        Long catalogId = jdbc.sql("select id from bi_table where canonical_id = ? and status = 'ACTIVE'")
                .param(canonical).query(Long.class).optional().orElse(null);
        return new TableView(t.id(), t.tableName(), t.sourceKind(), t.sourceName(), t.rowCount(), t.columns(),
                t.options(), schedules.view(t, schedulable), t.lastRefreshAt(), t.lastStatus(), t.lastError(),
                canonical, catalogId, t.createdAt(), t.updatedAt());
    }

    static String canonicalId(DataConnection c, String tableName) {
        return c.key() + "/" + ManagedStore.schemaFor(c.key()) + "/" + tableName;
    }
}
