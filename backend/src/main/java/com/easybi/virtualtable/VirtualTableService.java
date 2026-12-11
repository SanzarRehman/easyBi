package com.easybi.virtualtable;

import com.easybi.audit.AuditService;
import com.easybi.catalog.scan.SourceSnapshot;
import com.easybi.common.ApiError;
import com.easybi.common.ApiErrorsException;
import com.easybi.common.ApiException;
import com.easybi.connection.ConnectionRepository;
import com.easybi.connection.DataConnection;
import com.easybi.connection.SourceRegistry;
import com.easybi.identity.AppUser;
import com.easybi.virtualtable.VirtualTableApi.Column;
import com.easybi.virtualtable.VirtualTableApi.CreateRequest;
import com.easybi.virtualtable.VirtualTableApi.Drift;
import com.easybi.virtualtable.VirtualTableApi.Status;
import com.easybi.virtualtable.VirtualTableApi.UpdateRequest;
import com.easybi.virtualtable.VirtualTableApi.ValidateRequest;
import com.easybi.virtualtable.VirtualTableApi.Validation;
import com.easybi.virtualtable.VirtualTableApi.VirtualTableView;
import com.easybi.virtualtable.VirtualTableRepository.Stored;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Custom SQL tables: one read-only SELECT on a connection, checked by {@link CustomSql}, its columns discovered by a
 * zero-row run, and catalogued as a VIRTUAL table so datasets and access policies treat it like any table. Every
 * change is audited. Writing is for developers and data administrators (the controller checks the roles).
 */
@Service
public class VirtualTableService {

    static final Pattern NAME = Pattern.compile("[a-z][a-z0-9_]{0,62}");

    /** What an import of a custom SQL table did: created, or the parts it changed (empty: unchanged). */
    public record Applied(boolean created, List<String> changes) {
    }

    private final VirtualTableRepository repository;
    private final VirtualCatalog catalog;
    private final ColumnDiscovery discovery;
    private final ConnectionRepository connections;
    private final SourceRegistry sources;
    private final AuditService audit;
    private final JdbcClient jdbc;

    public VirtualTableService(VirtualTableRepository repository, VirtualCatalog catalog, ColumnDiscovery discovery,
                               ConnectionRepository connections, SourceRegistry sources, AuditService audit,
                               JdbcClient jdbc) {
        this.repository = repository;
        this.catalog = catalog;
        this.discovery = discovery;
        this.connections = connections;
        this.sources = sources;
        this.audit = audit;
        this.jdbc = jdbc;
    }

    // ---- reading --------------------------------------------------------------------------------------------------

    public List<VirtualTableView> list(Long connectionId) {
        return repository.list(connectionId).stream().map(s -> view(s, List.of())).toList();
    }

    public VirtualTableView get(long id) {
        return view(require(id), List.of());
    }

    public List<Stored> all() {
        return repository.list(null);
    }

    // ---- checking ---------------------------------------------------------------------------------------------------

    public Validation validate(ValidateRequest request) {
        if (request == null || request.connectionId() == null) {
            throw bad("Choose the connection (connectionId)");
        }
        DataConnection connection = connection(request.connectionId());
        CustomSql.Checked checked = check(connection, request.sql());
        List<Column> columns = discovery.discover(connection, checked.runnable());
        return new Validation(columns, checked.tables(), warnings(connection, checked.tables()));
    }

    private CustomSql.Checked check(DataConnection connection, String sql) {
        sources.requireCustomSqlAllowed(connection);
        return CustomSql.check(sql, sources.forConnection(connection).dialect());
    }

    // ---- changing ---------------------------------------------------------------------------------------------------

    @Transactional
    public VirtualTableView create(AppUser user, CreateRequest request) {
        if (request == null || request.connectionId() == null) {
            throw bad("Choose the connection (connectionId)");
        }
        DataConnection connection = connection(request.connectionId());
        String name = name(request.name());
        String description = description(request.description());
        if (repository.find(connection.id(), name).isPresent()) {
            throw new ApiException(HttpStatus.CONFLICT, "The connection already has a custom SQL table named '"
                    + name + "'");
        }
        CustomSql.Checked checked = check(connection, request.sql());
        List<Column> columns = discovery.discover(connection, checked.runnable());
        long id = repository.insert(connection.id(), name, description, checked, columns, user.username());
        repository.linkCatalog(id, catalog.write(connection.key(), name, description, columns));
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("connection", connection.key());
        details.put("name", name);
        details.put("columns", columns.size());
        details.put("tables", checked.tables());
        audit.record(user.username(), "VIRTUAL_TABLE_CREATED", "VIRTUAL_TABLE", id, details);
        return view(require(id), warnings(connection, checked.tables()));
    }

    @Transactional
    public VirtualTableView update(AppUser user, long id, UpdateRequest request) {
        if (request == null) {
            throw bad("The request is empty");
        }
        Stored current = require(id);
        DataConnection connection = connection(current.connectionId());
        String description = description(request.description());
        CustomSql.Checked checked = check(connection, request.sql() == null ? current.sql() : request.sql());
        List<Column> columns = discovery.discover(connection, checked.runnable());
        repository.update(id, description, checked, columns, user.username());
        repository.linkCatalog(id, catalog.write(connection.key(), current.name(), description, columns));
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("connection", connection.key());
        details.put("name", current.name());
        details.put("sqlChanged", !checked.sql().equals(current.sql()));
        details.put("descriptionChanged", !Objects.equals(description, current.description()));
        Drift drift = drift(current.columns(), columns);
        details.put("columnsAdded", drift.added());
        details.put("columnsRemoved", drift.removed());
        audit.record(user.username(), "VIRTUAL_TABLE_UPDATED", "VIRTUAL_TABLE", id, details);
        return view(require(id), warnings(connection, checked.tables()));
    }

    /**
     * Runs the SQL again and compares its columns: unchanged is OK; different columns are applied to the catalog and
     * marked SOURCE_CHANGED (datasets using a vanished column then report it); a failure is ERROR (catalog kept).
     */
    @Transactional
    public VirtualTableView refresh(AppUser user, long id) {
        Stored current = require(id);
        DataConnection connection = connection(current.connectionId());
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("connection", connection.key());
        details.put("name", current.name());
        try {
            List<Column> columns = discovery.discover(connection, check(connection, current.sql()).runnable());
            Drift drift = drift(current.columns(), columns);
            if (drift.empty()) {
                repository.refreshed(id, Status.OK, columns, current.drift(), null);
            } else {
                repository.refreshed(id, Status.SOURCE_CHANGED, columns, drift, null);
                catalog.write(connection.key(), current.name(), current.description(), columns);
            }
            details.put("status", drift.empty() ? Status.OK.name() : Status.SOURCE_CHANGED.name());
            details.put("drift", drift);
        } catch (ApiException e) {
            if (e.status() != HttpStatus.BAD_REQUEST && e.status() != HttpStatus.BAD_GATEWAY) {
                throw e;
            }
            String error = e.getMessage().length() > 1000 ? e.getMessage().substring(0, 1000) : e.getMessage();
            repository.refreshed(id, Status.ERROR, current.columns(), current.drift(), error);
            details.put("status", Status.ERROR.name());
            details.put("error", error);
        }
        audit.record(user.username(), "VIRTUAL_TABLE_REFRESHED", "VIRTUAL_TABLE", id, details);
        return view(require(id), List.of());
    }

    /** Deletes the table (409 while datasets use it, unless {@code force}: they then report it missing). */
    @Transactional
    public void delete(AppUser user, long id, boolean force) {
        Stored current = require(id);
        long datasets = repository.datasetCount(current.catalogTableId());
        if (datasets > 0 && !force) {
            throw new ApiException(HttpStatus.CONFLICT, datasets + " dataset(s) use this custom SQL table; delete "
                    + "them first or pass force=true");
        }
        catalog.remove(current.catalogTableId());
        repository.delete(id);
        audit.record(user.username(), "VIRTUAL_TABLE_DELETED", "VIRTUAL_TABLE", id, Map.of("connection",
                current.connectionKey(), "name", current.name(), "datasets", datasets, "force", force));
    }

    /** Creates or updates a custom SQL table from a metadata bundle (the SQL travels, never credentials). */
    @Transactional
    public Applied apply(AppUser user, String connectionKey, String name, String description, String sql) {
        DataConnection connection = connections.findByKey(connectionKey).orElseThrow(() -> bad("Connection '"
                + connectionKey + "' does not exist here"));
        String checkedName = name(name);
        var existing = repository.find(connection.id(), checkedName);
        if (existing.isEmpty()) {
            create(user, new CreateRequest(connection.id(), checkedName, description, sql));
            return new Applied(true, List.of());
        }
        Stored current = existing.get();
        List<String> changes = new ArrayList<>();
        String wantedSql = sql == null ? null : sql.strip();
        if (wantedSql == null || !wantedSql.equals(current.sql())) {
            changes.add("sql");
        }
        if (!Objects.equals(description(description), current.description())) {
            changes.add("description");
        }
        if (!changes.isEmpty()) {
            update(user, current.id(), new UpdateRequest(description, sql));
        }
        return new Applied(false, changes);
    }

    // ---- helpers ------------------------------------------------------------------------------------------------

    static Drift drift(List<Column> before, List<Column> after) {
        Map<String, Column> old = new LinkedHashMap<>();
        before.forEach(c -> old.put(c.name(), c));
        Map<String, Column> now = new LinkedHashMap<>();
        after.forEach(c -> now.put(c.name(), c));
        List<String> added = now.keySet().stream().filter(n -> !old.containsKey(n)).toList();
        List<String> removed = old.keySet().stream().filter(n -> !now.containsKey(n)).toList();
        List<String> changed = now.keySet().stream()
                .filter(n -> old.containsKey(n) && !old.get(n).dataType().equals(now.get(n).dataType())).toList();
        return new Drift(added, removed, changed);
    }

    /** Warnings about the tables the SQL reads that have row or column policies: those do not apply inside it. */
    List<String> warnings(DataConnection connection, List<String> tables) {
        List<String> warnings = new ArrayList<>();
        for (String table : tables) {
            String[] parts = table.toLowerCase(Locale.ROOT).split("\\.");
            String name = parts[parts.length - 1];
            String schema = parts.length > 1 ? parts[parts.length - 2] : null;
            boolean restricted = jdbc.sql("""
                            select exists (select 1 from bi_table t join bi_schema s on s.id = t.schema_id
                                           where s.source_id = :key and lower(t.name) = :name
                                             and (cast(:schema as text) is null or lower(s.name) = :schema)
                                             and (exists (select 1 from row_policy p
                                                          where p.table_canonical_id = t.canonical_id and p.enabled)
                                                  or exists (select 1 from column_policy p
                                                             where p.table_canonical_id = t.canonical_id
                                                               and p.enabled)))""")
                    .param("key", connection.key()).param("name", name).param("schema", schema)
                    .query(Boolean.class).single();
            if (restricted) {
                warnings.add("The SQL reads " + table + ", which has row or column policies. They do not apply "
                        + "inside custom SQL: add matching policies to this custom SQL table.");
            }
        }
        return warnings;
    }

    private VirtualTableView view(Stored s, List<String> warnings) {
        return new VirtualTableView(s.id(), s.connectionId(), s.connectionKey(), s.connectionName(), s.name(),
                s.description(), s.sql(), s.status(), s.columns(), s.drift(), s.lastError(), s.checkedAt(),
                s.catalogTableId(), SourceSnapshot.VIRTUAL_SCHEMA, repository.datasetCount(s.catalogTableId()),
                warnings, s.createdBy(), s.createdAt(), s.updatedBy(), s.updatedAt());
    }

    private Stored require(long id) {
        return repository.find(id).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND,
                "Custom SQL table not found"));
    }

    private DataConnection connection(long id) {
        DataConnection c = connections.find(id).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND,
                "Connection not found"));
        if (!c.usable()) {
            throw new ApiException(HttpStatus.CONFLICT, "The connection is disabled");
        }
        return c;
    }

    private static String name(String name) {
        if (name == null || !NAME.matcher(name).matches()) {
            throw new ApiErrorsException(HttpStatus.BAD_REQUEST, new ApiError("INVALID_NAME", "The name must start "
                    + "with a letter and use only a-z, 0-9 and _ (max 63)", "name", null, null, null));
        }
        return name;
    }

    private static String description(String description) {
        if (description != null && description.length() > 2000) {
            throw bad("The description is too long (max 2000 characters)");
        }
        return description == null || description.isBlank() ? null : description.strip();
    }

    private static ApiException bad(String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, message);
    }
}
