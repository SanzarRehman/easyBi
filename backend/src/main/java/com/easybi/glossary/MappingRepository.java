package com.easybi.glossary;

import com.easybi.glossary.GlossaryApi.MappingView;
import com.easybi.glossary.GlossaryApi.TargetStatus;
import com.easybi.glossary.GlossaryApi.TargetType;
import com.easybi.glossary.GlossaryApi.TermForObject;
import com.easybi.glossary.GlossaryApi.TermRef;
import com.easybi.glossary.GlossaryApi.TermStatus;
import com.easybi.identity.AppUser;
import com.easybi.identity.Role;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Storage of term mappings (SEM-03). Catalog targets are resolved by canonical id on every read, so a mapping
 * follows its table or column through rescans (a changed table gets its columns re-created with new ids).
 */
@Repository
class MappingRepository {

    /** A catalog object as found by id: its canonical id and whether it is still in the source. */
    record CatalogTarget(String canonicalId, boolean active) {
    }

    /**
     * Mappings with their targets resolved. Dataset mappings are only listed when {@code :everything} is true or
     * the user may read the dataset (as the dataset list decides: workspace members, viewers only once published).
     */
    private static final String RESOLVED = """
            select m.id, m.term_id, m.target_type, m.canonical_id, m.dataset_id, m.field_name, m.created_at,
                   cu.username as created_by,
                   tb.id as table_id, tb.status as table_status, ts.name as table_schema, tb.name as table_name,
                   co.id as column_id, ct.id as column_table_id, ct.status as column_table_status,
                   cs.name as column_schema, ct.name as column_table, co.name as column_name,
                   ds.name as dataset_name,
                   exists (select 1 from bi_dataset_field f where f.dataset_id = m.dataset_id
                           and f.name = m.field_name) as field_exists,
                   dc.id as connection_id,
                   g.key as term_key, g.name as term_name, g.definition as term_definition, g.status as term_status,
                   g.certified as term_certified, r.id as replacement_id, r.key as replacement_key,
                   r.name as replacement_name, r.status as replacement_status
            from glossary_term_mapping m
            join glossary_term g on g.id = m.term_id
            left join glossary_term r on r.id = g.replacement_id
            join app_user cu on cu.id = m.created_by
            left join bi_table tb on m.target_type = 'TABLE' and tb.canonical_id = m.canonical_id
            left join bi_schema ts on ts.id = tb.schema_id
            left join bi_column co on m.target_type = 'COLUMN' and co.canonical_id = m.canonical_id
            left join bi_table ct on ct.id = co.table_id
            left join bi_schema cs on cs.id = ct.schema_id
            left join bi_dataset ds on ds.id = m.dataset_id
            left join data_connection dc on dc.key = coalesce(ts.source_id, cs.source_id)
            where (m.dataset_id is null or cast(:everything as boolean) or exists (
                    select 1 from workspace_member wm
                    join workspace w on w.id = wm.workspace_id and w.archived_at is null
                    where wm.workspace_id = ds.workspace_id and wm.user_id = :userId
                      and (wm.role in ('ADMIN', 'CONTRIBUTOR') or ds.status = 'PUBLISHED')))
            """;

    private final JdbcClient jdbc;

    MappingRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    Optional<CatalogTarget> table(long tableId) {
        return jdbc.sql("select canonical_id, status from bi_table where id = ?").param(tableId)
                .query((rs, i) -> new CatalogTarget(rs.getString(1), "ACTIVE".equals(rs.getString(2)))).optional();
    }

    Optional<CatalogTarget> column(long columnId) {
        return jdbc.sql("""
                        select c.canonical_id, t.status from bi_column c join bi_table t on t.id = c.table_id
                        where c.id = ?""")
                .param(columnId)
                .query((rs, i) -> new CatalogTarget(rs.getString(1), "ACTIVE".equals(rs.getString(2)))).optional();
    }

    long insert(long termId, TargetType type, String targetKey, Long catalogId, String canonicalId, Long datasetId,
                String field, long userId) {
        return jdbc.sql("""
                        insert into glossary_term_mapping (term_id, target_type, target_key, catalog_id, canonical_id,
                                                           dataset_id, field_name, created_by)
                        values (?, ?, ?, ?, ?, ?, ?, ?) returning id""")
                .params(termId, type.name(), targetKey, catalogId, canonicalId, datasetId, field, userId)
                .query(Long.class).single();
    }

    /** Deletes one mapping of a term; returns its type and target key, or empty when there is none. */
    Optional<String[]> delete(long termId, long mappingId) {
        return jdbc.sql("""
                        delete from glossary_term_mapping where term_id = ? and id = ?
                        returning target_type, target_key""")
                .params(termId, mappingId)
                .query((rs, i) -> new String[] {rs.getString(1), rs.getString(2)}).optional();
    }

    /** The mappings of a term; {@code user} null lists every one (for history snapshots). */
    List<MappingView> forTerm(long termId, AppUser user) {
        return bind(jdbc.sql(RESOLVED + " and m.term_id = :termId order by m.target_type, m.target_key"), user)
                .param("termId", termId).query((rs, i) -> view(rs)).list();
    }

    /** Terms mapped to a table or to one of its columns. */
    List<TermForObject> forTable(String tableCanonicalId, AppUser user) {
        return bind(jdbc.sql(RESOLVED + """
                         and ((m.target_type = 'TABLE' and m.target_key = :key)
                              or (m.target_type = 'COLUMN' and left(m.target_key, length(:prefix)) = :prefix))
                        order by lower(g.name), m.target_key"""), user)
                .param("key", tableCanonicalId).param("prefix", tableCanonicalId + "/")
                .query((rs, i) -> termFor(rs)).list();
    }

    /** Terms mapped to exactly this target. */
    List<TermForObject> forTarget(TargetType type, String targetKey, AppUser user) {
        return bind(jdbc.sql(RESOLVED + """
                         and m.target_type = :type and m.target_key = :key
                        order by lower(g.name)"""), user)
                .param("type", type.name()).param("key", targetKey).query((rs, i) -> termFor(rs)).list();
    }

    /** Terms mapped to a dataset or to one of its fields. */
    List<TermForObject> forDataset(long datasetId, AppUser user) {
        return bind(jdbc.sql(RESOLVED + " and m.dataset_id = :datasetId order by lower(g.name), m.target_key"),
                user).param("datasetId", datasetId).query((rs, i) -> termFor(rs)).list();
    }

    private static JdbcClient.StatementSpec bind(JdbcClient.StatementSpec spec, AppUser user) {
        boolean everything = user == null || user.hasRole(Role.PLATFORM_ADMIN);
        return spec.param("everything", everything).param("userId", user == null ? 0L : user.id());
    }

    private static TermForObject termFor(ResultSet rs) throws SQLException {
        TermStatus status = TermStatus.valueOf(rs.getString("term_status"));
        long replacement = rs.getLong("replacement_id");
        TermRef replacementRef = rs.wasNull() ? null : new TermRef(replacement, rs.getString("replacement_key"),
                rs.getString("replacement_name"), TermStatus.valueOf(rs.getString("replacement_status")));
        return new TermForObject(rs.getLong("term_id"), rs.getString("term_key"), rs.getString("term_name"),
                rs.getString("term_definition"), status,
                rs.getBoolean("term_certified") && status == TermStatus.APPROVED, replacementRef, view(rs));
    }

    private static MappingView view(ResultSet rs) throws SQLException {
        TargetType type = TargetType.valueOf(rs.getString("target_type"));
        String canonicalId = rs.getString("canonical_id");
        Long datasetId = TermRepository.nullableLong(rs, "dataset_id");
        String field = rs.getString("field_name");
        Long targetId;
        Long tableId = null;
        String label;
        TargetStatus status;
        switch (type) {
            case TABLE -> {
                targetId = TermRepository.nullableLong(rs, "table_id");
                tableId = targetId;
                label = targetId == null ? readable(canonicalId)
                        : rs.getString("table_schema") + "." + rs.getString("table_name");
                status = catalogStatus(targetId, rs.getString("table_status"));
            }
            case COLUMN -> {
                targetId = TermRepository.nullableLong(rs, "column_id");
                tableId = TermRepository.nullableLong(rs, "column_table_id");
                label = targetId == null ? readable(canonicalId) : rs.getString("column_schema") + "."
                        + rs.getString("column_table") + "." + rs.getString("column_name");
                status = catalogStatus(targetId, rs.getString("column_table_status"));
            }
            case DATASET -> {
                targetId = datasetId;
                label = rs.getString("dataset_name");
                status = TargetStatus.ACTIVE;
            }
            default -> {
                targetId = datasetId;
                label = rs.getString("dataset_name") + "." + field;
                status = rs.getBoolean("field_exists") ? TargetStatus.ACTIVE : TargetStatus.MISSING;
            }
        }
        return new MappingView(rs.getLong("id"), type, targetId, tableId, canonicalId, datasetId, field, label,
                status, TermRepository.nullableLong(rs, "connection_id"), rs.getString("created_by"),
                rs.getObject("created_at", OffsetDateTime.class));
    }

    private static TargetStatus catalogStatus(Long id, String tableStatus) {
        if (id == null) {
            return TargetStatus.MISSING;
        }
        return "ACTIVE".equals(tableStatus) ? TargetStatus.ACTIVE : TargetStatus.REMOVED;
    }

    /** "source/schema/table/column" becomes "schema.table.column" (names unescaped). */
    static String readable(String canonicalId) {
        if (canonicalId == null) {
            return null;
        }
        String[] parts = canonicalId.split("/");
        StringBuilder label = new StringBuilder();
        for (int i = 1; i < parts.length; i++) {
            if (!label.isEmpty()) {
                label.append('.');
            }
            label.append(URLDecoder.decode(parts[i].replace("+", "%2B"), StandardCharsets.UTF_8));
        }
        return label.isEmpty() ? canonicalId : label.toString();
    }
}
