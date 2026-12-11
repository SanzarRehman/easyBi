package com.easybi.catalog.scan;

import com.easybi.catalog.scan.SourceSnapshot.ColumnMeta;
import com.easybi.catalog.scan.SourceSnapshot.ConstraintMeta;
import com.easybi.catalog.scan.SourceSnapshot.IndexMeta;
import com.easybi.catalog.scan.SourceSnapshot.SchemaMeta;
import com.easybi.catalog.scan.SourceSnapshot.TableMeta;
import java.sql.Array;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Applies a {@link SourceSnapshot} to the platform catalog, idempotently.
 *
 * <p>Tables are compared by fingerprint: new tables are inserted, changed ones rewritten, unchanged ones only get
 * fresh statistics, and tables no longer in the source are marked REMOVED, never deleted, so reports that used
 * them can still be traced (META-10, META-11, META-12). A FULL scan rewrites every table regardless of fingerprint.
 * Everything happens in one transaction: readers never see a half-applied scan.
 */
@Component
public class CatalogWriter {

    private static final int BATCH_SIZE = 1000;

    private final JdbcClient jdbc;
    private final JdbcTemplate jdbcTemplate;

    public CatalogWriter(JdbcClient jdbc, JdbcTemplate jdbcTemplate) {
        this.jdbc = jdbc;
        this.jdbcTemplate = jdbcTemplate;
    }

    public record WriteResult(int added, int changed, int removed, int unchanged) {
    }

    private record ExistingTable(long id, String fingerprint, String status) {
    }

    private record ExistingSchema(long id, String status) {
    }

    @Transactional
    public WriteResult apply(String sourceId, long scanJobId, boolean fullRewrite, SourceSnapshot snapshot) {
        return apply(sourceId, scanJobId, fullRewrite, snapshot, true);
    }

    /**
     * Applies a snapshot that holds only some objects (a retry of failed objects, META-15): its schemas and tables
     * are written, nothing else is marked removed.
     */
    @Transactional
    public WriteResult applyPartial(String sourceId, long scanJobId, SourceSnapshot snapshot) {
        return apply(sourceId, scanJobId, true, snapshot, false);
    }

    private WriteResult apply(String sourceId, long scanJobId, boolean fullRewrite, SourceSnapshot snapshot,
                              boolean complete) {
        List<Change> changes = new ArrayList<>();
        Map<String, Long> schemaIds = applySchemas(sourceId, scanJobId, snapshot.schemas(), changes, complete);

        Map<String, ExistingTable> existing = new HashMap<>();
        jdbc.sql("""
                        select t.id, t.canonical_id, t.fingerprint, t.status
                        from bi_table t join bi_schema s on s.id = t.schema_id
                        where s.source_id = ? and t.object_type <> 'VIRTUAL' and s.name <> ?""")
                .params(sourceId, SourceSnapshot.VIRTUAL_SCHEMA)
                .query(rs -> {
                    existing.put(rs.getString("canonical_id"),
                            new ExistingTable(rs.getLong("id"), rs.getString("fingerprint"), rs.getString("status")));
                });

        int added = 0;
        int changed = 0;
        int unchanged = 0;
        Set<String> seen = new HashSet<>();
        List<Object[]> statsOnly = new ArrayList<>();
        List<PendingChildren> rewrites = new ArrayList<>();

        for (TableMeta table : snapshot.tables()) {
            Long schemaId = schemaIds.get(table.schema());
            if (schemaId == null) {
                continue; // schema filtered out or not usable
            }
            String canonicalId = CanonicalIds.table(sourceId, table.schema(), table.name());
            seen.add(canonicalId);
            String fingerprint = table.fingerprint();
            ExistingTable current = existing.get(canonicalId);

            if (current == null) {
                long id = insertTable(schemaId, canonicalId, table, fingerprint, scanJobId);
                rewrites.add(new PendingChildren(id, canonicalId, table, false));
                changes.add(new Change("TABLE", canonicalId, "ADDED"));
                added++;
            } else if (fullRewrite || !current.fingerprint().equals(fingerprint) || "REMOVED".equals(current.status())) {
                boolean structureChanged = !current.fingerprint().equals(fingerprint);
                updateTable(current.id(), table, fingerprint, scanJobId, structureChanged);
                rewrites.add(new PendingChildren(current.id(), canonicalId, table, true));
                if ("REMOVED".equals(current.status())) {
                    changes.add(new Change("TABLE", canonicalId, "RESTORED"));
                    changed++;
                } else if (structureChanged) {
                    changes.add(new Change("TABLE", canonicalId, "CHANGED"));
                    changed++;
                } else {
                    unchanged++;
                }
            } else {
                statsOnly.add(new Object[] {table.rowEstimate(), table.sizeBytes(), scanJobId, current.id()});
                unchanged++;
            }
        }

        jdbcTemplate.batchUpdate("""
                update bi_table set row_estimate = ?, size_bytes = ?, last_seen_scan = ? where id = ?""",
                statsOnly, new int[] {Types.BIGINT, Types.BIGINT, Types.BIGINT, Types.BIGINT});
        writeChildren(sourceId, rewrites);

        int removed = 0;
        for (Map.Entry<String, ExistingTable> entry : existing.entrySet()) {
            if (complete && !seen.contains(entry.getKey()) && "ACTIVE".equals(entry.getValue().status())) {
                jdbc.sql("update bi_table set status = 'REMOVED', removed_at = now(), updated_at = now() where id = ?")
                        .param(entry.getValue().id()).update();
                changes.add(new Change("TABLE", entry.getKey(), "REMOVED"));
                removed++;
            }
        }

        recordChanges(scanJobId, changes);
        return new WriteResult(added, changed, removed, unchanged);
    }

    private Map<String, Long> applySchemas(String sourceId, long scanJobId, List<SchemaMeta> schemas,
                                           List<Change> changes, boolean complete) {
        Map<String, ExistingSchema> existing = new HashMap<>();
        jdbc.sql("select id, name, status from bi_schema where source_id = ? and name <> ?")
                .params(sourceId, SourceSnapshot.VIRTUAL_SCHEMA)
                .query(rs -> {
                    existing.put(rs.getString("name"), new ExistingSchema(rs.getLong("id"), rs.getString("status")));
                });

        Map<String, Long> ids = new HashMap<>();
        for (SchemaMeta schema : schemas) {
            if (SourceSnapshot.VIRTUAL_SCHEMA.equals(schema.name())) {
                continue; // reserved for custom SQL tables
            }
            String canonicalId = CanonicalIds.schema(sourceId, schema.name());
            ExistingSchema current = existing.get(schema.name());
            if (current == null) {
                long id = jdbc.sql("""
                                insert into bi_schema (source_id, canonical_id, name, db_comment, first_seen_scan,
                                                       last_seen_scan)
                                values (?, ?, ?, ?, ?, ?) returning id""")
                        .params(sourceId, canonicalId, schema.name(), schema.comment(), scanJobId, scanJobId)
                        .query(Long.class).single();
                ids.put(schema.name(), id);
                changes.add(new Change("SCHEMA", canonicalId, "ADDED"));
            } else {
                jdbc.sql("""
                                update bi_schema set db_comment = ?, last_seen_scan = ?, status = 'ACTIVE',
                                                     removed_at = null
                                where id = ?""")
                        .params(schema.comment(), scanJobId, current.id()).update();
                ids.put(schema.name(), current.id());
                if ("REMOVED".equals(current.status())) {
                    changes.add(new Change("SCHEMA", canonicalId, "RESTORED"));
                }
            }
        }
        for (Map.Entry<String, ExistingSchema> entry : existing.entrySet()) {
            if (complete && !ids.containsKey(entry.getKey()) && "ACTIVE".equals(entry.getValue().status())) {
                jdbc.sql("update bi_schema set status = 'REMOVED', removed_at = now() where id = ?")
                        .param(entry.getValue().id()).update();
                changes.add(new Change("SCHEMA", CanonicalIds.schema(sourceId, entry.getKey()), "REMOVED"));
            }
        }
        return ids;
    }

    private long insertTable(long schemaId, String canonicalId, TableMeta t, String fingerprint, long scanJobId) {
        return jdbc.sql("""
                        insert into bi_table (schema_id, canonical_id, name, object_type, db_comment, view_definition,
                                              row_estimate, size_bytes, column_count, fingerprint, first_seen_scan,
                                              last_seen_scan, last_changed_scan, search_text)
                        values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) returning id""")
                .params(schemaId, canonicalId, t.name(), t.objectType().name(), t.comment(), t.viewDefinition(),
                        t.rowEstimate(), t.sizeBytes(), t.columns().size(), fingerprint, scanJobId, scanJobId,
                        scanJobId, SearchText.forTable(t, null))
                .query(Long.class).single();
    }

    private void updateTable(long id, TableMeta t, String fingerprint, long scanJobId, boolean structureChanged) {
        String aiDescription = jdbc.sql("select ai_description from bi_table where id = ?").param(id)
                .query(String.class).optional().orElse(null);
        jdbc.sql("""
                        update bi_table set object_type = ?, db_comment = ?, view_definition = ?, row_estimate = ?,
                               size_bytes = ?, column_count = ?, fingerprint = ?, last_seen_scan = ?,
                               last_changed_scan = case when ? then ? else last_changed_scan end,
                               status = 'ACTIVE', removed_at = null, updated_at = now(), search_text = ?
                        where id = ?""")
                .params(t.objectType().name(), t.comment(), t.viewDefinition(), t.rowEstimate(), t.sizeBytes(),
                        t.columns().size(), fingerprint, scanJobId, structureChanged, scanJobId,
                        SearchText.forTable(t, aiDescription), id)
                .update();
    }

    private record PendingChildren(long tableId, String canonicalId, TableMeta table, boolean replaceExisting) {
    }

    /** Columns, constraints and indexes, written in JDBC batches (tens of thousands of rows on a first scan). */
    private void writeChildren(String sourceId, List<PendingChildren> pending) {
        List<Long> replaced = pending.stream().filter(PendingChildren::replaceExisting)
                .map(PendingChildren::tableId).toList();
        // The AI descriptions are read before the old rows go, and written back onto the new ones.
        restoreColumnAiDescriptionsAfter(pending, () -> {
            if (!replaced.isEmpty()) {
                List<Object[]> ids = replaced.stream().map(id -> new Object[] {id}).toList();
                jdbcTemplate.batchUpdate("delete from bi_column where table_id = ?", ids);
                jdbcTemplate.batchUpdate("delete from bi_constraint where table_id = ?", ids);
                jdbcTemplate.batchUpdate("delete from bi_index where table_id = ?", ids);
            }
            insertChildren(sourceId, pending);
        });
    }

    private void insertChildren(String sourceId, List<PendingChildren> pending) {
        List<Object[]> columnRows = new ArrayList<>();
        for (PendingChildren p : pending) {
            for (ColumnMeta c : p.table().columns()) {
                columnRows.add(new Object[] {p.tableId(), p.canonicalId() + "/" + c.name(), c.name(), c.ordinal(),
                        c.dataType(), c.charLength(), c.numericPrecision(), c.numericScale(), c.nullable(),
                        c.defaultValue(), c.comment()});
            }
        }
        jdbcTemplate.batchUpdate("""
                        insert into bi_column (table_id, canonical_id, name, ordinal, data_type, char_length,
                                               numeric_precision, numeric_scale, nullable, default_value, db_comment)
                        values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
                columnRows, new int[] {Types.BIGINT, Types.VARCHAR, Types.VARCHAR, Types.INTEGER,
                        Types.VARCHAR, Types.INTEGER, Types.INTEGER, Types.INTEGER, Types.BOOLEAN, Types.VARCHAR,
                        Types.VARCHAR});

        List<Object[]> constraintRows = new ArrayList<>();
        List<Object[]> indexRows = new ArrayList<>();
        for (PendingChildren p : pending) {
            for (ConstraintMeta k : p.table().constraints()) {
                String ref = k.refTable() == null ? null : CanonicalIds.table(sourceId, k.refSchema(), k.refTable());
                constraintRows.add(new Object[] {p.tableId(), k.name(), k.type().name(), k.columns(), ref,
                        k.refColumns(), k.definition()});
            }
            for (IndexMeta i : p.table().indexes()) {
                indexRows.add(new Object[] {p.tableId(), i.name(), i.unique(), i.primary(), i.columns(),
                        i.definition()});
            }
        }
        jdbcTemplate.execute((Connection con) -> {
            batchWithArrays(con, """
                    insert into bi_constraint (table_id, name, constraint_type, columns, ref_table_canonical_id,
                                               ref_columns, definition)
                    values (?, ?, ?, ?, ?, ?, ?)""", constraintRows, new int[] {4, 6});
            batchWithArrays(con, """
                    insert into bi_index (table_id, name, is_unique, is_primary, columns, definition)
                    values (?, ?, ?, ?, ?, ?)""", indexRows, new int[] {5});
            return null;
        });
    }

    /**
     * AI column descriptions and their review status live on bi_column rows, which a rewrite deletes. Keep them
     * across the rewrite for columns that still exist, so a re-scan never throws away AI output or its review.
     * (Table-level AI descriptions live on bi_table, which is updated in place and never loses them.)
     */
    private void restoreColumnAiDescriptionsAfter(List<PendingChildren> pending, Runnable rewrite) {
        List<Long> tableIds = pending.stream().filter(PendingChildren::replaceExisting)
                .map(PendingChildren::tableId).toList();
        Map<String, String[]> saved = new HashMap<>();
        for (List<Long> chunk : chunks(tableIds)) {
            jdbc.sql("""
                            select canonical_id, ai_description, ai_status from bi_column
                            where table_id in (:ids) and (ai_description is not null or ai_status <> 'NONE')""")
                    .param("ids", chunk)
                    .query(rs -> {
                        saved.put(rs.getString("canonical_id"),
                                new String[] {rs.getString("ai_description"), rs.getString("ai_status")});
                    });
        }
        rewrite.run();
        if (!saved.isEmpty()) {
            List<Object[]> rows = saved.entrySet().stream()
                    .map(e -> new Object[] {e.getValue()[0], e.getValue()[1], e.getKey()}).toList();
            jdbcTemplate.batchUpdate("update bi_column set ai_description = ?, ai_status = ? where canonical_id = ?",
                    rows);
        }
    }

    private static List<List<Long>> chunks(List<Long> ids) {
        List<List<Long>> chunks = new ArrayList<>();
        for (int i = 0; i < ids.size(); i += BATCH_SIZE) {
            chunks.add(ids.subList(i, Math.min(ids.size(), i + BATCH_SIZE)));
        }
        return chunks;
    }

    /** Batch insert where some parameters (1-based positions in arrayParams) are text[] values. */
    @SuppressWarnings("unchecked")
    private static void batchWithArrays(Connection con, String sql, List<Object[]> rows, int[] arrayParams)
            throws SQLException {
        if (rows.isEmpty()) {
            return;
        }
        Set<Integer> arrays = new HashSet<>();
        for (int p : arrayParams) {
            arrays.add(p);
        }
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            int inBatch = 0;
            for (Object[] row : rows) {
                for (int i = 0; i < row.length; i++) {
                    Object value = row[i];
                    if (arrays.contains(i + 1)) {
                        List<String> list = (List<String>) value;
                        Array array = list == null ? null : con.createArrayOf("text", list.toArray());
                        ps.setArray(i + 1, array);
                    } else {
                        ps.setObject(i + 1, value);
                    }
                }
                ps.addBatch();
                if (++inBatch == BATCH_SIZE) {
                    ps.executeBatch();
                    inBatch = 0;
                }
            }
            if (inBatch > 0) {
                ps.executeBatch();
            }
        }
    }

    private record Change(String objectType, String canonicalId, String changeType) {
    }

    private void recordChanges(long scanJobId, List<Change> changes) {
        List<Object[]> rows = changes.stream()
                .map(c -> new Object[] {scanJobId, c.objectType(), c.canonicalId(), c.changeType()}).toList();
        jdbcTemplate.batchUpdate("""
                insert into bi_schema_change (scan_job_id, object_type, canonical_id, change_type)
                values (?, ?, ?, ?)""", rows,
                new int[] {Types.BIGINT, Types.VARCHAR, Types.VARCHAR, Types.VARCHAR});
    }
}
