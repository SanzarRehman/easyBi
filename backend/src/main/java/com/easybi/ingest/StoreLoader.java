package com.easybi.ingest;

import com.easybi.common.ApiException;
import com.easybi.connector.dialect.PostgresDialect;
import com.easybi.datastore.ManagedStore;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.HexFormat;
import java.util.List;
import java.util.stream.Collectors;
import org.postgresql.PGConnection;
import org.postgresql.copy.PGCopyOutputStream;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * Loads rows into the managed data store. The rows are streamed with COPY into a fresh table inside one
 * transaction, which then drops the old table and renames the new one: readers see either the old data or the new,
 * never a half-loaded table, and a failed load leaves the old table untouched.
 */
@Component
public class StoreLoader {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final PostgresDialect SQL = PostgresDialect.INSTANCE;

    private final ManagedStore store;
    private final long maxRows;

    public StoreLoader(ManagedStore store, IngestProperties properties) {
        this.store = store;
        this.maxRows = properties.imports().maxRows();
    }

    /** Receives the rows of a load, as COPY-ready values (null: empty cell) in column order. */
    public interface RowSink {
        void row(List<String> values) throws IOException;
    }

    /** Produces the rows of a load. */
    public interface Producer {
        void produce(RowSink sink) throws IOException;
    }

    /** Replaces {@code table} in the connection's schema with the produced rows. Returns the row count. */
    public long load(String connectionKey, String table, List<ColumnSpec> columns, String comment,
                     Producer producer) {
        Names.table(table);
        String schema = ManagedStore.schemaFor(connectionKey);
        String staging = "__load_" + HexFormat.of().formatHex(randomBytes());
        try (Connection c = store.writer().getConnection()) {
            c.setAutoCommit(false);
            try {
                try (Statement s = c.createStatement()) {
                    s.execute("create schema if not exists " + SQL.quote(schema));
                    s.execute("create table " + SQL.table(schema, staging) + " (" + columns.stream()
                            .map(col -> SQL.quote(col.name()) + " " + col.type().sqlType())
                            .collect(Collectors.joining(", ")) + ")");
                }
                long rows = copy(c, SQL.table(schema, staging), columns.size(), producer);
                try (Statement s = c.createStatement()) {
                    s.execute("drop table if exists " + SQL.table(schema, table));
                    s.execute("alter table " + SQL.table(schema, staging) + " rename to " + SQL.quote(table));
                    if (comment != null) {
                        s.execute("comment on table " + SQL.table(schema, table) + " is " + literal(comment));
                    }
                    grant(s, schema, table);
                }
                c.commit();
                analyze(c, schema, table);
                return rows;
            } catch (SQLException | IOException | RuntimeException e) {
                if (!c.getAutoCommit()) {
                    c.rollback();
                }
                throw e;
            }
        } catch (SQLException e) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "The data could not be stored ("
                    + (e.getSQLState() == null ? "database error" : "SQL state " + e.getSQLState()) + ")");
        } catch (IOException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "The data could not be read: " + e.getMessage());
        }
    }

    /** Drops an imported table (no error if it is already gone). */
    public void drop(String connectionKey, String table) {
        Names.table(table);
        store.writerJdbc().sql("drop table if exists " + SQL.table(ManagedStore.schemaFor(connectionKey), table))
                .update();
    }

    private long copy(Connection c, String target, int width, Producer producer) throws SQLException, IOException {
        PGConnection pg = c.unwrap(PGConnection.class);
        long[] count = {0};
        try (PGCopyOutputStream out = new PGCopyOutputStream(pg, "copy " + target
                + " from stdin with (format csv, null '')");
             Writer w = new BufferedWriter(new OutputStreamWriter(out, StandardCharsets.UTF_8), 1 << 16)) {
            producer.produce(values -> {
                if (++count[0] > maxRows) {
                    throw new ApiException(HttpStatus.BAD_REQUEST, "The data has more than " + maxRows
                            + " rows, the import limit (easybi.connectors.imports.max-rows)");
                }
                writeRow(w, values, width);
            });
        }
        return count[0];
    }

    /** One CSV line: every value quoted (so empty text stays empty text), null as an empty unquoted field. */
    static void writeRow(Writer w, List<String> values, int width) throws IOException {
        for (int i = 0; i < width; i++) {
            if (i > 0) {
                w.write(',');
            }
            String v = i < values.size() ? values.get(i) : null;
            if (v != null) {
                w.write('"');
                w.write(v.indexOf('"') >= 0 ? v.replace("\"", "\"\"") : v);
                w.write('"');
            }
        }
        w.write('\n');
    }

    private void grant(Statement s, String schema, String table) throws SQLException {
        String reader = store.readUsername();
        if (reader != null) {
            s.execute("grant usage on schema " + SQL.quote(schema) + " to " + SQL.quote(reader));
            s.execute("grant select on " + SQL.table(schema, table) + " to " + SQL.quote(reader));
        }
    }

    /** Fresh statistics for the planner; a failure here does not fail the load. */
    private static void analyze(Connection c, String schema, String table) {
        try {
            c.setAutoCommit(true);
            try (Statement s = c.createStatement()) {
                s.execute("analyze " + SQL.table(schema, table));
            }
        } catch (SQLException e) {
            org.slf4j.LoggerFactory.getLogger(StoreLoader.class).warn("ANALYZE of {}.{} failed: {}", schema, table,
                    e.getSQLState());
        }
    }

    static String literal(String text) {
        return "'" + text.replace("\0", "").replace("'", "''") + "'";
    }

    private static byte[] randomBytes() {
        byte[] b = new byte[6];
        RANDOM.nextBytes(b);
        return b;
    }
}
