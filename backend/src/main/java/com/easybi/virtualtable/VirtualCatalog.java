package com.easybi.virtualtable;

import com.easybi.catalog.scan.CanonicalIds;
import com.easybi.catalog.scan.SearchText;
import com.easybi.catalog.scan.SourceSnapshot;
import com.easybi.catalog.scan.SourceSnapshot.ColumnMeta;
import com.easybi.catalog.scan.SourceSnapshot.ObjectType;
import com.easybi.catalog.scan.SourceSnapshot.TableMeta;
import com.easybi.virtualtable.VirtualTableApi.Column;
import java.util.ArrayList;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Keeps the catalog entry of each custom SQL table: a table of object type VIRTUAL in the reserved schema
 * {@value SourceSnapshot#VIRTUAL_SCHEMA} of its connection, with the discovered columns. Column rows are updated in
 * place (not rewritten), so their ids, AI descriptions and glossary mappings survive a refresh.
 */
@Component
public class VirtualCatalog {

    private final JdbcClient jdbc;

    public VirtualCatalog(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public static String canonicalId(String connectionKey, String name) {
        return CanonicalIds.table(connectionKey, SourceSnapshot.VIRTUAL_SCHEMA, name);
    }

    /** Creates or updates the catalog table (active again if it was removed) and returns its id. */
    public long write(String connectionKey, String name, String description, List<Column> columns) {
        long schemaId = schema(connectionKey);
        String canonical = canonicalId(connectionKey, name);
        List<ColumnMeta> metas = new ArrayList<>();
        for (int i = 0; i < columns.size(); i++) {
            Column c = columns.get(i);
            metas.add(new ColumnMeta(c.name(), i + 1, c.dataType(), null, null, null, c.nullable(), null, null));
        }
        TableMeta meta = new TableMeta(SourceSnapshot.VIRTUAL_SCHEMA, name, ObjectType.VIRTUAL, description, null,
                null, null, metas, List.of(), List.of());
        Long existing = jdbc.sql("select id from bi_table where canonical_id = ?").param(canonical)
                .query(Long.class).optional().orElse(null);
        long tableId;
        if (existing == null) {
            tableId = jdbc.sql("""
                            insert into bi_table (schema_id, canonical_id, name, object_type, db_comment, column_count,
                                                  fingerprint, search_text)
                            values (?, ?, ?, 'VIRTUAL', ?, ?, ?, ?) returning id""")
                    .params(schemaId, canonical, name, description, columns.size(), meta.fingerprint(),
                            SearchText.forTable(meta, null))
                    .query(Long.class).single();
        } else {
            tableId = existing;
            String ai = jdbc.sql("select ai_description from bi_table where id = ?").param(tableId)
                    .query(String.class).optional().orElse(null);
            jdbc.sql("""
                            update bi_table set schema_id = ?, object_type = 'VIRTUAL', db_comment = ?,
                                   column_count = ?, fingerprint = ?, search_text = ?, status = 'ACTIVE',
                                   removed_at = null, updated_at = now()
                            where id = ?""")
                    .params(schemaId, description, columns.size(), meta.fingerprint(), SearchText.forTable(meta, ai),
                            tableId)
                    .update();
        }
        List<String> names = new ArrayList<>();
        for (ColumnMeta c : metas) {
            names.add(c.name());
            jdbc.sql("""
                            insert into bi_column (table_id, canonical_id, name, ordinal, data_type, nullable)
                            values (?, ?, ?, ?, ?, ?)
                            on conflict (canonical_id) do update set ordinal = excluded.ordinal,
                                data_type = excluded.data_type, nullable = excluded.nullable""")
                    .params(tableId, canonical + "/" + c.name(), c.name(), c.ordinal(), c.dataType(), c.nullable())
                    .update();
        }
        jdbc.sql("delete from bi_column where table_id = :table and not (name in (:names))")
                .param("table", tableId).param("names", names).update();
        return tableId;
    }

    /** Marks the catalog table REMOVED (never deleted: history, policies and lineage keep their references). */
    public void remove(Long tableId) {
        if (tableId != null) {
            jdbc.sql("""
                            update bi_table set status = 'REMOVED', removed_at = now(), updated_at = now()
                            where id = ? and status = 'ACTIVE'""")
                    .param(tableId).update();
        }
    }

    private long schema(String connectionKey) {
        String canonical = CanonicalIds.schema(connectionKey, SourceSnapshot.VIRTUAL_SCHEMA);
        jdbc.sql("""
                        insert into bi_schema (source_id, canonical_id, name, db_comment)
                        values (?, ?, ?, 'Custom SQL tables defined in EasyBI')
                        on conflict (canonical_id) do update set status = 'ACTIVE', removed_at = null""")
                .params(connectionKey, canonical, SourceSnapshot.VIRTUAL_SCHEMA).update();
        return jdbc.sql("select id from bi_schema where canonical_id = ?").param(canonical).query(Long.class)
                .single();
    }
}
