package com.easybi.ingest;

import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Database copies: companion connections ({@code data_copy_link}) and copied tables ({@code data_copy_table}). */
@Repository
public class CopyRepository {

    /** A copied table; {@code sizeBytes} is what the last load wrote (approximate). */
    public record CopyTable(long importTableId, long sourceConnectionId, long sourceTableId, String sourceCanonicalId,
                            String targetCanonicalId, long rowLimit, boolean truncated, Long sizeBytes) {
    }

    private static final String COLUMNS = """
            ct.import_table_id, ct.source_connection_id, ct.source_table_id, ct.source_canonical_id,
            ct.target_canonical_id, ct.row_limit, ct.truncated, ct.size_bytes""";

    private final JdbcClient jdbc;

    public CopyRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<Long> copyConnectionOf(long sourceConnectionId) {
        return jdbc.sql("select copy_connection_id from data_copy_link where source_connection_id = ?")
                .param(sourceConnectionId).query(Long.class).optional();
    }

    public Optional<Long> sourceConnectionOf(long copyConnectionId) {
        return jdbc.sql("select source_connection_id from data_copy_link where copy_connection_id = ?")
                .param(copyConnectionId).query(Long.class).optional();
    }

    public void link(long copyConnectionId, long sourceConnectionId) {
        jdbc.sql("insert into data_copy_link (copy_connection_id, source_connection_id) values (?, ?)")
                .params(copyConnectionId, sourceConnectionId).update();
    }

    /** Keys of every companion connection (their schemas hold all copies, for the size cap). */
    public List<String> copyConnectionKeys() {
        return jdbc.sql("""
                        select c.key from data_copy_link l join data_connection c on c.id = l.copy_connection_id
                        order by c.key""").query(String.class).list();
    }

    public void save(CopyTable t) {
        jdbc.sql("""
                        insert into data_copy_table (import_table_id, source_connection_id, source_table_id,
                            source_canonical_id, target_canonical_id, row_limit, truncated, size_bytes)
                        values (?, ?, ?, ?, ?, ?, ?, ?)
                        on conflict (import_table_id) do update set source_connection_id = excluded.source_connection_id,
                            source_table_id = excluded.source_table_id,
                            source_canonical_id = excluded.source_canonical_id,
                            target_canonical_id = excluded.target_canonical_id, row_limit = excluded.row_limit,
                            truncated = excluded.truncated, size_bytes = excluded.size_bytes""")
                .params(t.importTableId(), t.sourceConnectionId(), t.sourceTableId(), t.sourceCanonicalId(),
                        t.targetCanonicalId(), t.rowLimit(), t.truncated(), t.sizeBytes())
                .update();
    }

    public Optional<CopyTable> table(long importTableId) {
        return jdbc.sql("select " + COLUMNS + " from data_copy_table ct where ct.import_table_id = ?")
                .param(importTableId).query(CopyTable.class).optional();
    }

    public List<CopyTable> tables(long copyConnectionId) {
        return jdbc.sql("select " + COLUMNS + " from data_copy_table ct join data_import_table it "
                        + "on it.id = ct.import_table_id where it.connection_id = ? order by it.table_name")
                .param(copyConnectionId).query(CopyTable.class).list();
    }
}
