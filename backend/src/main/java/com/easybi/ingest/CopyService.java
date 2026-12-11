package com.easybi.ingest;

import com.easybi.audit.AuditService;
import com.easybi.common.ApiException;
import com.easybi.connection.ConnectionService;
import com.easybi.connection.DataConnection;
import com.easybi.connection.SourceRegistry;
import com.easybi.connector.ConnectorRegistry;
import com.easybi.connector.DatabaseCopyConnector;
import com.easybi.connector.ImportConnector.SourceKind;
import com.easybi.connector.LiveDatabaseConnector;
import com.easybi.connector.dialect.MySqlDialect;
import com.easybi.connector.dialect.SqlDialect;
import com.easybi.connector.dialect.SqlServerDialect;
import com.easybi.dataset.DatasetModel.DataKind;
import com.easybi.datastore.ManagedStore;
import com.easybi.identity.AppUser;
import com.easybi.ingest.CopyApi.CopyRequest;
import com.easybi.ingest.CopyApi.CopyTableView;
import com.easybi.ingest.CopyApi.CopyView;
import com.easybi.ingest.CopyApi.Limits;
import com.easybi.ingest.CopyRepository.CopyTable;
import com.easybi.ingest.ImportApi.RunView;
import com.easybi.ingest.ImportRepository.ImportTable;
import com.easybi.ingest.ImportRepository.Trigger;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * Import mode for live databases: chosen tables of a PostgreSQL, MySQL/MariaDB or SQL Server connection are copied
 * into the managed data store under the connection's companion (type {@link DatabaseCopyConnector}), where they
 * are catalogued like other imports and can be joined with CSV, Excel and API data.
 *
 * <p>The source is only ever read: in a read-only transaction of the connection's read-only pool, {@code fetchSize}
 * rows at a time, with a statement timeout, never more than the table's row limit. All copies together are capped at
 * {@code maxTotalMb}. The source table's row and column policies also apply to its copy (see
 * {@link com.easybi.access.AccessPlanner}).
 */
@Service
public class CopyService {

    private static final Set<String> INTEGER_TYPES = Set.of("smallint", "integer", "int", "int2", "int4", "int8",
            "bigint", "tinyint", "mediumint", "year", "serial", "bigserial", "smallserial");
    private static final Set<String> FLOAT_TYPES = Set.of("real", "double", "float", "float4", "float8");

    private final ConnectionService connections;
    private final ConnectorRegistry types;
    private final SourceRegistry sources;
    private final ManagedStore store;
    private final StoreLoader loader;
    private final ImportRepository imports;
    private final CopyRepository copies;
    private final ImportRunner runner;
    private final ImportSchedules schedules;
    private final AuditService audit;
    private final JdbcClient jdbc;
    private final CopyProperties properties;
    private final long maxRows;
    private final int maxColumns;

    public CopyService(ConnectionService connections, ConnectorRegistry types, SourceRegistry sources,
                       ManagedStore store, StoreLoader loader, ImportRepository imports, CopyRepository copies,
                       ImportRunner runner, ImportSchedules schedules, AuditService audit, JdbcClient jdbc,
                       CopyProperties properties, IngestProperties ingest) {
        this.connections = connections;
        this.types = types;
        this.sources = sources;
        this.store = store;
        this.loader = loader;
        this.imports = imports;
        this.copies = copies;
        this.runner = runner;
        this.schedules = schedules;
        this.audit = audit;
        this.jdbc = jdbc;
        this.properties = properties;
        this.maxRows = Math.min(properties.maxRowLimit(), ingest.imports().maxRows());
        this.maxColumns = ingest.imports().maxColumns();
    }

    /** What is copied from a live connection. */
    public CopyView view(long liveConnectionId) {
        DataConnection live = live(liveConnectionId);
        Long copyId = copies.copyConnectionOf(live.id()).orElse(null);
        DataConnection copy = copyId == null ? null : connections.require(copyId);
        List<CopyTableView> tables = new ArrayList<>();
        if (copy != null) {
            for (CopyTable t : copies.tables(copy.id())) {
                imports.table(t.importTableId()).ifPresent(it -> tables.add(view(copy, it, t)));
            }
        }
        return new CopyView(live.id(), copyId, copy == null ? null : copy.key(), tables, limits());
    }

    /** Copies a table of the live connection (again, with new settings, if it is copied already). */
    public RunView copy(AppUser user, long liveConnectionId, CopyRequest request) {
        if (request == null || request.sourceTableId() == null) {
            throw bad("Choose the table to copy (sourceTableId)");
        }
        DataConnection live = live(liveConnectionId);
        if (!live.usable()) {
            throw new ApiException(HttpStatus.CONFLICT, "The connection is disabled");
        }
        Source source = source(live, request.sourceTableId());
        long rowLimit = rowLimit(request.rowLimit());
        ImportSchedules.Schedule schedule = request.schedule() == null ? null : schedules.validate(request.schedule());
        DataConnection copy = companion(user, live);
        String table = request.tableName() == null || request.tableName().isBlank() ? defaultName(source)
                : Names.table(request.tableName());
        ImportTable existing = imports.table(copy.id(), table).orElse(null);
        if (existing != null) {
            CopyTable current = copies.table(existing.id()).orElse(null);
            if (current == null || current.sourceTableId() != source.id()) {
                throw new ApiException(HttpStatus.CONFLICT, "The copy table '" + table + "' already holds another "
                        + "table; choose a different tableName");
            }
        }
        Long owner = existing != null && existing.ownerId() != null ? existing.ownerId() : user.id();
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("table", table);
        details.put("source", live.key() + ":" + source.schema() + "." + source.name());
        details.put("rowLimit", rowLimit);
        audit.record(user.username(), "IMPORT_STARTED", "CONNECTION", copy.id(), details);
        ImportRunner.Job job = new ImportRunner.Job(copy, table, Trigger.UPLOAD, user.username(), owner, List.of(),
                null);
        return runner.start(job, () -> {
            long rows = load(live, source, copy, table, rowLimit, owner);
            if (schedule != null) {
                imports.table(copy.id(), table).ifPresent(t -> schedules.apply(t, schedule));
            }
            return rows;
        });
    }

    /** Copies a table again with its stored source and row limit, and the source's current columns. */
    RunView refresh(DataConnection copy, ImportTable table, Trigger trigger, String actor, boolean inline) {
        CopyTable stored = copies.table(table.id()).orElseThrow(() -> new ApiException(HttpStatus.CONFLICT,
                "The table '" + table.tableName() + "' has no recorded source; copy it again"));
        ImportRunner.Job job = new ImportRunner.Job(copy, table.tableName(), trigger, actor, table.ownerId(),
                List.of(), null);
        ImportRunner.Load load = () -> {
            if (stored.sourceConnectionId() == null) {
                throw new ApiException(HttpStatus.CONFLICT, "The source connection of this copy was deleted; the "
                        + "copy keeps its last data and its source's policies");
            }
            DataConnection live = connections.require(stored.sourceConnectionId());
            if (!live.usable()) {
                throw new ApiException(HttpStatus.CONFLICT, "The source connection " + live.name()
                        + " is disabled");
            }
            return load(live, source(live, stored.sourceTableId()), copy, table.tableName(), stored.rowLimit(),
                    table.ownerId());
        };
        return inline ? runner.runNow(job, load) : runner.start(job, load);
    }

    boolean isCopy(DataConnection c) {
        return types.find(c.type()).orElse(null) instanceof DatabaseCopyConnector;
    }

    // ---- loading ------------------------------------------------------------------------------------------------

    private long load(DataConnection live, Source source, DataConnection copy, String table, long rowLimit,
                      Long owner) {
        List<ColumnSpec> columns = columns(source);
        long budget = properties.maxTotalBytes() - usedBytes(copy.key(), table);
        if (budget <= 0) {
            throw bad("Copied tables already use the space allowed for copies ("
                    + properties.maxTotalMb() + " MB, easybi.connectors.copy.max-total-mb); delete copies or "
                    + "lower row limits");
        }
        Stats stats = new Stats();
        long rows = loader.load(copy.key(), table, columns, "Copied from " + live.name() + ": " + source.schema()
                + "." + source.name(), sink -> read(live, source, columns, rowLimit, budget, stats, sink));
        Map<String, Object> options = new LinkedHashMap<>();
        options.put("sourceConnection", live.key());
        options.put("sourceSchema", source.schema());
        options.put("sourceTable", source.name());
        options.put("rowLimit", rowLimit);
        imports.saveLoaded(copy.id(), table, SourceKind.DATABASE.name(), source.schema() + "." + source.name(),
                options, columns, rows, owner);
        ImportTable saved = imports.table(copy.id(), table).orElseThrow();
        copies.save(new CopyTable(saved.id(), live.id(), source.id(), source.canonicalId(),
                ImportTables.canonicalId(copy, table), rowLimit, stats.truncated, stats.bytes));
        return rows;
    }

    private void read(DataConnection live, Source source, List<ColumnSpec> columns, long rowLimit, long budget,
                      Stats stats, StoreLoader.RowSink sink) throws IOException {
        try {
            sources.inReadOnlyTransaction(live, (c, dialect) -> {
                readRows(c, dialect, source, columns, rowLimit, budget, stats, sink);
                return null;
            });
        } catch (UncheckedIOException e) {
            throw e.getCause();
        } catch (SQLException e) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "The source table could not be read: "
                    + SourceRegistry.safeMessage(e, Map.of()));
        }
    }

    void readRows(Connection c, SqlDialect dialect, Source source, List<ColumnSpec> columns, long rowLimit,
                          long budget, Stats stats, StoreLoader.RowSink sink) throws SQLException {
        String sql = select(dialect, source, columns, rowLimit + 1);
        try (PreparedStatement st = c.prepareStatement(sql, ResultSet.TYPE_FORWARD_ONLY,
                ResultSet.CONCUR_READ_ONLY)) {
            st.setFetchSize(dialect instanceof MySqlDialect ? Integer.MIN_VALUE : properties.fetchSize());
            st.setQueryTimeout(properties.statementTimeoutSeconds());
            st.setMaxRows((int) Math.min(Integer.MAX_VALUE, rowLimit + 1));
            try (ResultSet rs = st.executeQuery()) {
                long count = 0;
                while (rs.next()) {
                    if (++count > rowLimit) {
                        stats.truncated = true;
                        break;
                    }
                    List<String> values = new ArrayList<>(columns.size());
                    for (int i = 0; i < columns.size(); i++) {
                        String v = value(rs, i + 1, columns.get(i).type(), source.types().get(i));
                        stats.bytes += v == null ? 1 : v.length() + 1;
                        values.add(v);
                    }
                    if (stats.bytes > budget) {
                        throw bad("The copy would pass the space allowed for copies (" + properties.maxTotalMb()
                                + " MB in all, easybi.connectors.copy.max-total-mb); lower the row limit");
                    }
                    try {
                        sink.row(values);
                    } catch (IOException e) {
                        throw new UncheckedIOException(e);
                    }
                }
            }
        }
    }

    /** The read of a source table: the columns by name, at most {@code limit} rows. */
    static String select(SqlDialect dialect, Source source, List<ColumnSpec> columns, long limit) {
        String list = columns.stream().map(c -> dialect.quote(c.sourceName())).collect(Collectors.joining(", "));
        String from = dialect.table(source.schema(), source.name());
        if (dialect instanceof SqlServerDialect) {
            return "select top (" + limit + ") " + list + " from " + from;
        }
        return "select " + list + " from " + from + " limit " + limit;
    }

    /** A value as COPY text (null for SQL NULL). */
    static String value(ResultSet rs, int i, ColumnType type, String sourceType) throws SQLException {
        String base = base(sourceType);
        return switch (type) {
            case INTEGER, NUMBER -> {
                if (FLOAT_TYPES.contains(base)) {
                    double d = rs.getDouble(i);
                    yield rs.wasNull() || !Double.isFinite(d) ? null : BigDecimal.valueOf(d).toPlainString();
                }
                BigDecimal v = rs.getBigDecimal(i);
                yield v == null ? null : v.toPlainString();
            }
            case BOOLEAN -> {
                boolean b = rs.getBoolean(i);
                yield rs.wasNull() ? null : Boolean.toString(b);
            }
            case DATE -> {
                LocalDate d = rs.getObject(i, LocalDate.class);
                yield d == null ? null : d.toString();
            }
            case TIMESTAMP -> {
                if (zoned(sourceType)) {
                    OffsetDateTime t = rs.getObject(i, OffsetDateTime.class);
                    yield t == null ? null : t.withOffsetSameInstant(ZoneOffset.UTC).toLocalDateTime().toString();
                }
                LocalDateTime t = rs.getObject(i, LocalDateTime.class);
                yield t == null ? null : t.toString();
            }
            case TEXT -> rs.getString(i);
        };
    }

    /** The column type a source column is stored as. */
    static ColumnType columnType(String sourceType) {
        return switch (DataKind.of(sourceType)) {
            case BOOLEAN -> ColumnType.BOOLEAN;
            case DATE -> ColumnType.DATE;
            case TIMESTAMP -> ColumnType.TIMESTAMP;
            case TEXT -> ColumnType.TEXT;
            case NUMBER -> {
                String base = base(sourceType);
                boolean unsignedBig = base.equals("bigint")
                        && sourceType.toLowerCase(Locale.ROOT).contains("unsigned");
                yield INTEGER_TYPES.contains(base) && !unsignedBig ? ColumnType.INTEGER : ColumnType.NUMBER;
            }
        };
    }

    private static boolean zoned(String sourceType) {
        String t = sourceType == null ? "" : sourceType.toLowerCase(Locale.ROOT);
        return t.contains("with time zone") || t.startsWith("timestamptz") || t.startsWith("datetimeoffset");
    }

    private static String base(String sourceType) {
        return sourceType == null ? "" : sourceType.toLowerCase(Locale.ROOT).trim().split("[ (]", 2)[0];
    }

    private static List<ColumnSpec> columns(Source source) {
        List<String> names = Names.columns(source.columns());
        List<ColumnSpec> out = new ArrayList<>();
        for (int i = 0; i < names.size(); i++) {
            out.add(new ColumnSpec(source.columns().get(i), names.get(i), columnType(source.types().get(i)), null));
        }
        return out;
    }

    /** Bytes the copies use in the managed store, without the table being replaced. */
    long usedBytes(String exceptConnectionKey, String exceptTable) {
        List<String> schemas = copies.copyConnectionKeys().stream().map(ManagedStore::schemaFor).toList();
        if (schemas.isEmpty()) {
            return 0;
        }
        return store.writerJdbc().sql("""
                        select coalesce(sum(pg_total_relation_size(c.oid)), 0) from pg_class c
                        join pg_namespace n on n.oid = c.relnamespace
                        where c.relkind = 'r' and n.nspname in (:schemas)
                          and not (n.nspname = :schema and c.relname = :table)""")
                .param("schemas", schemas)
                .param("schema", exceptConnectionKey == null ? "" : ManagedStore.schemaFor(exceptConnectionKey))
                .param("table", exceptTable == null ? "" : exceptTable)
                .query(Long.class).single();
    }

    static final class Stats {
        long bytes;
        boolean truncated;
    }

    // ---- connections and tables ----------------------------------------------------------------------------------

    private DataConnection live(long id) {
        DataConnection c = connections.require(id);
        if (!(types.find(c.type()).orElse(null) instanceof LiveDatabaseConnector)) {
            throw bad("Only live database connections (PostgreSQL, MySQL/MariaDB, SQL Server) have an import "
                    + "mode; this is a " + c.type() + " connection");
        }
        return c;
    }

    private synchronized DataConnection companion(AppUser user, DataConnection live) {
        Long existing = copies.copyConnectionOf(live.id()).orElse(null);
        if (existing != null) {
            return connections.require(existing);
        }
        DataConnection copy = connections.createInternal(user, DatabaseCopyConnector.ID, live.name() + " (copy)");
        copies.link(copy.id(), live.id());
        return copy;
    }

    /** A catalogued table or view of the live connection, with its columns in order. */
    record Source(long id, String canonicalId, String schema, String name, List<String> columns,
                  List<String> types) {
    }

    private Source source(DataConnection live, long tableId) {
        record Row(long id, String canonicalId, String schema, String name, String objectType) {
        }
        Row row = jdbc.sql("""
                        select t.id, t.canonical_id, s.name as schema, t.name, t.object_type
                        from bi_table t join bi_schema s on s.id = t.schema_id
                        where t.id = ? and s.source_id = ? and t.status = 'ACTIVE'""")
                .params(tableId, live.key())
                .query((rs, i) -> new Row(rs.getLong("id"), rs.getString("canonical_id"), rs.getString("schema"),
                        rs.getString("name"), rs.getString("object_type")))
                .optional()
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Table " + tableId + " is not a "
                        + "catalogued table of " + live.name() + "; scan the connection first"));
        if ("VIRTUAL".equals(row.objectType())) {
            throw bad("Custom SQL tables are not copied; copy the tables their SQL reads");
        }
        List<String> names = new ArrayList<>();
        List<String> dataTypes = new ArrayList<>();
        jdbc.sql("select name, data_type from bi_column where table_id = ? order by ordinal").param(row.id())
                .query(rs -> {
                    names.add(rs.getString("name"));
                    dataTypes.add(rs.getString("data_type"));
                });
        if (names.isEmpty()) {
            throw bad("The table " + row.schema() + "." + row.name() + " has no columns in the catalog");
        }
        if (names.size() > maxColumns) {
            throw bad("The table has more than " + maxColumns + " columns, the import limit");
        }
        return new Source(row.id(), row.canonicalId(), row.schema(), row.name(), names, dataTypes);
    }

    private static String defaultName(Source source) {
        String name = Names.sanitize(source.name());
        return name == null ? "table_" + source.id() : name;
    }

    private long rowLimit(Long requested) {
        if (requested == null) {
            return Math.min(properties.defaultRowLimit(), maxRows);
        }
        if (requested < 1 || requested > maxRows) {
            throw bad("rowLimit must be between 1 and " + maxRows + " (easybi.connectors.copy.max-row-limit)");
        }
        return requested;
    }

    private Limits limits() {
        double used = store.available() ? usedBytes(null, null) / (1024.0 * 1024.0) : 0;
        return new Limits(Math.min(properties.defaultRowLimit(), maxRows), maxRows, properties.maxTotalMb(),
                Math.round(used * 100) / 100.0);
    }

    private CopyTableView view(DataConnection copy, ImportTable t, CopyTable c) {
        String canonical = ImportTables.canonicalId(copy, t.tableName());
        Long catalogId = jdbc.sql("select id from bi_table where canonical_id = ? and status = 'ACTIVE'")
                .param(canonical).query(Long.class).optional().orElse(null);
        Object schema = t.options().get("sourceSchema");
        Object table = t.options().get("sourceTable");
        return new CopyTableView(t.tableName(), c.sourceTableId(), schema == null ? null : schema.toString(),
                table == null ? null : table.toString(), c.rowLimit(), c.truncated(), c.sizeBytes(), t.rowCount(),
                t.lastRefreshAt(), t.lastStatus(), t.lastError(), schedules.view(t, true), canonical, catalogId);
    }

    private static ApiException bad(String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, message);
    }
}
