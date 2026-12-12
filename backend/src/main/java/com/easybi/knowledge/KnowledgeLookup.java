package com.easybi.knowledge;

import com.easybi.knowledge.KnowledgeModel.ColumnKnowledge;
import com.easybi.knowledge.KnowledgeModel.ColumnRole;
import com.easybi.knowledge.KnowledgeModel.TableKind;
import com.easybi.knowledge.KnowledgeModel.TableKnowledge;
import com.easybi.knowledge.KnowledgeModel.ValueMeaning;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reads the prepared knowledge of catalog tables: descriptions (database comment first, else the AI's unless
 * rejected), kinds, grains, column roles, units and code meanings, and whether the table was empty when profiled.
 * It carries no row data except the code values a reviewer or the AI attached a meaning to; callers decide what a
 * user may see.
 */
@Component
public class KnowledgeLookup {

    private final JdbcClient jdbc;
    private final JsonMapper json;

    public KnowledgeLookup(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    public TableKnowledge table(long tableId) {
        return tables(List.of(tableId)).get(tableId);
    }

    /** Knowledge of the given tables, by id; tables that do not exist are left out. */
    public Map<Long, TableKnowledge> tables(Collection<Long> tableIds) {
        if (tableIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, Map<String, ColumnKnowledge>> columns = new HashMap<>();
        jdbc.sql("""
                        select c.table_id, c.name, c.db_comment, c.ai_description, c.ai_status, c.ai_role, c.ai_unit,
                               cast(c.ai_values as text) as ai_values,
                               coalesce(k.ai_use, 'DRAFTS') = 'DRAFTS' as drafts
                        from bi_column c join bi_table t on t.id = c.table_id
                        left join knowledge_schema_setting k on k.schema_id = t.schema_id
                        where c.table_id in (:ids) order by c.table_id, c.ordinal""")
                .param("ids", tableIds)
                .query(rs -> {
                    String comment = blankToNull(rs.getString("db_comment"));
                    String status = rs.getString("ai_status");
                    boolean rejected = !usable(status, rs.getBoolean("drafts"));
                    String ai = rejected ? null : blankToNull(rs.getString("ai_description"));
                    ColumnKnowledge column = new ColumnKnowledge(rs.getString("name"),
                            comment != null ? comment : ai, comment != null ? "COMMENT" : ai != null ? "AI" : null,
                            status, rejected ? null : ColumnRole.parse(rs.getString("ai_role")),
                            rejected ? null : blankToNull(rs.getString("ai_unit")),
                            rejected ? List.of() : values(rs.getString("ai_values")));
                    columns.computeIfAbsent(rs.getLong("table_id"), k -> new LinkedHashMap<>())
                            .put(column.name(), column);
                });
        Map<Long, TableKnowledge> tables = new LinkedHashMap<>();
        jdbc.sql("""
                        select t.id, t.db_comment, t.ai_description, t.ai_status, t.ai_kind, t.ai_grain,
                               p.sample_rows, coalesce(k.ai_use, 'DRAFTS') = 'DRAFTS' as drafts
                        from bi_table t left join bi_table_profile p on p.table_id = t.id
                        left join knowledge_schema_setting k on k.schema_id = t.schema_id
                        where t.id in (:ids)""")
                .param("ids", tableIds)
                .query(rs -> {
                    long id = rs.getLong("id");
                    String comment = blankToNull(rs.getString("db_comment"));
                    String status = rs.getString("ai_status");
                    boolean drafts = rs.getBoolean("drafts");
                    boolean rejected = !usable(status, drafts);
                    String ai = rejected ? null : blankToNull(rs.getString("ai_description"));
                    long sampleRows = rs.getLong("sample_rows");
                    Boolean empty = rs.wasNull() ? null : sampleRows == 0;
                    tables.put(id, new TableKnowledge(id, comment != null ? comment : ai,
                            comment != null ? "COMMENT" : ai != null ? "AI" : null, status,
                            rejected ? null : TableKind.parse(rs.getString("ai_kind")),
                            rejected ? null : blankToNull(rs.getString("ai_grain")), empty,
                            columns.getOrDefault(id, Map.of()), drafts));
                });
        return tables;
    }

    /** Stored code meanings: a JSON array of {value, meaning}; anything else reads as none. */
    List<ValueMeaning> values(String text) {
        if (text == null) {
            return List.of();
        }
        JsonNode node = json.readTree(text);
        List<ValueMeaning> values = new ArrayList<>();
        for (JsonNode item : node) {
            if (item.path("value").isString() && item.path("meaning").isString()) {
                values.add(new ValueMeaning(item.path("value").asString(), item.path("meaning").asString()));
            }
        }
        return List.copyOf(values);
    }

    /** AI fields in this state reach the model: approved ones always, drafts when the schema allows them. */
    static boolean usable(String status, boolean draftsAllowed) {
        return "APPROVED".equals(status) || draftsAllowed && "SUGGESTED".equals(status);
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
