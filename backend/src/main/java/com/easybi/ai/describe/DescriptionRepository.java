package com.easybi.ai.describe;

import com.easybi.ai.describe.DescriptionApi.ColumnDescription;
import com.easybi.ai.describe.DescriptionApi.DescriptionView;
import com.easybi.catalog.CatalogViews.Page;
import com.easybi.catalog.CatalogViews.TableSummary;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** Reads and writes AI descriptions and their review state on catalog tables and columns. */
@Repository
public class DescriptionRepository {

    private final JdbcClient jdbc;
    private final JdbcTemplate jdbcTemplate;

    public DescriptionRepository(JdbcClient jdbc, JdbcTemplate jdbcTemplate) {
        this.jdbc = jdbc;
        this.jdbcTemplate = jdbcTemplate;
    }

    public Optional<DescriptionView> view(long tableId) {
        List<ColumnDescription> columns = jdbc.sql("""
                        select name, data_type, db_comment, ai_description, ai_status from bi_column
                        where table_id = ? order by ordinal""")
                .param(tableId)
                .query((rs, i) -> new ColumnDescription(rs.getString("name"), rs.getString("data_type"),
                        rs.getString("db_comment"), rs.getString("ai_description"), rs.getString("ai_status")))
                .list();
        return jdbc.sql("""
                        select t.id, t.schema_id, s.name as schema_name, t.name, t.object_type, t.db_comment,
                               t.ai_description, t.ai_status, t.ai_model, t.ai_generated_at, t.ai_reviewed_by,
                               t.ai_reviewed_at
                        from bi_table t join bi_schema s on s.id = t.schema_id
                        where t.id = ?""")
                .param(tableId)
                .query((rs, i) -> new DescriptionView(rs.getLong("id"), rs.getLong("schema_id"),
                        rs.getString("schema_name"), rs.getString("name"), rs.getString("object_type"),
                        rs.getString("db_comment"), rs.getString("ai_description"), rs.getString("ai_status"),
                        rs.getString("ai_model"), rs.getObject("ai_generated_at", OffsetDateTime.class),
                        rs.getString("ai_reviewed_by"), rs.getObject("ai_reviewed_at", OffsetDateTime.class),
                        columns))
                .optional();
    }

    /** Stores a fresh suggestion. Columns whose description was already approved keep it. */
    @Transactional
    public void saveSuggestion(long tableId, String tableText, Map<String, String> columnTexts, String model,
                               String searchWords) {
        jdbc.sql("""
                        update bi_table set ai_description = ?, ai_status = 'SUGGESTED', ai_model = ?,
                               ai_generated_at = now(), ai_reviewed_by = null, ai_reviewed_at = null,
                               search_text = search_text || ' ' || ?
                        where id = ?""")
                .params(tableText, model, searchWords, tableId).update();
        List<Object[]> rows = columnTexts.entrySet().stream()
                .map(e -> new Object[] {e.getValue(), tableId, e.getKey()}).toList();
        jdbcTemplate.batchUpdate("""
                update bi_column set ai_description = ?, ai_status = 'SUGGESTED'
                where table_id = ? and name = ? and ai_status <> 'APPROVED'""", rows);
    }

    public void reviewTable(long tableId, String status, String description, String reviewer, String searchWords) {
        jdbc.sql("""
                        update bi_table set ai_description = ?, ai_status = ?, ai_reviewed_by = ?,
                               ai_reviewed_at = now(),
                               search_text = case when ? is null then search_text else search_text || ' ' || ? end
                        where id = ?""")
                .params(description, status, reviewer, searchWords, searchWords, tableId).update();
    }

    public void reviewColumn(long tableId, String column, String status, String description) {
        jdbc.sql("update bi_column set ai_description = ?, ai_status = ? where table_id = ? and name = ?")
                .params(description, status, tableId, column).update();
    }

    /** Tables with an AI description in {@code status}, for the review queue. */
    public Page<TableSummary> tablesWithStatus(String status, Long schemaId, int page, int size) {
        long total = jdbc.sql("""
                        select count(*) from bi_table t
                        where t.status = 'ACTIVE' and t.ai_status = :status
                          and (cast(:schemaId as bigint) is null or t.schema_id = :schemaId)""")
                .param("status", status).param("schemaId", schemaId).query(Long.class).single();
        List<TableSummary> items = jdbc.sql("""
                        select t.id, t.schema_id, s.name as schema_name, t.name, t.object_type, t.db_comment,
                               t.ai_description, t.ai_status, t.row_estimate, t.column_count,
                               dc.id as connection_id, dc.name as connection_name, dc.type as connection_type
                        from bi_table t join bi_schema s on s.id = t.schema_id
                        left join data_connection dc on dc.key = s.source_id
                        where t.status = 'ACTIVE' and t.ai_status = :status
                          and (cast(:schemaId as bigint) is null or t.schema_id = :schemaId)
                        order by s.name, t.name limit :limit offset :offset""")
                .param("status", status).param("schemaId", schemaId).param("limit", size)
                .param("offset", page * size)
                .query((rs, i) -> new TableSummary(rs.getLong("id"), rs.getString("schema_name"),
                        rs.getString("name"), rs.getString("object_type"), rs.getString("db_comment"),
                        rs.getString("ai_description"), nullableLong(rs, "row_estimate"), rs.getInt("column_count"),
                        rs.getLong("schema_id"), rs.getString("ai_status"), nullableLong(rs, "connection_id"),
                        rs.getString("connection_name"), rs.getString("connection_type")))
                .list();
        return new Page<>(items, page, size, total);
    }

    private static Long nullableLong(ResultSet rs, String column) throws SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : value;
    }
}
