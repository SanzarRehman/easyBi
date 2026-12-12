package com.easybi.knowledge.docs;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Active tables (and, on demand, their columns) of one schema by name, case-insensitive. A name written as
 * {@code schema.table} matches when the schema is this one. Built once per read or decision; not shared.
 */
final class SchemaNames {

    record Table(long id, String name, String description) {
    }

    record Column(long id, String name, String description) {
    }

    private final JdbcClient jdbc;
    private final String schema;
    private final Map<String, Table> tables = new HashMap<>();
    private final Map<Long, Map<String, Column>> columns = new HashMap<>();

    SchemaNames(JdbcClient jdbc, long schemaId) {
        this.jdbc = jdbc;
        this.schema = jdbc.sql("select name from bi_schema where id = ?").param(schemaId).query(String.class)
                .optional().orElse("");
        jdbc.sql("""
                        select id, name, coalesce(case when ai_status = 'APPROVED' then ai_description end, db_comment,
                                                  ai_description) as description
                        from bi_table where schema_id = ? and status = 'ACTIVE' order by name""")
                .param(schemaId)
                .query((rs, i) -> new Table(rs.getLong("id"), rs.getString("name"), rs.getString("description")))
                .list().forEach(t -> tables.putIfAbsent(t.name().toLowerCase(Locale.ROOT), t));
    }

    String schema() {
        return schema;
    }

    List<Table> tables() {
        return tables.values().stream().sorted((a, b) -> a.name().compareTo(b.name())).toList();
    }

    Optional<Table> table(String name) {
        if (name == null || name.isBlank()) {
            return Optional.empty();
        }
        String key = name.strip().replace("\"", "").toLowerCase(Locale.ROOT);
        String prefix = schema.toLowerCase(Locale.ROOT) + ".";
        if (key.startsWith(prefix)) {
            key = key.substring(prefix.length());
        }
        return Optional.ofNullable(tables.get(key));
    }

    Optional<Column> column(long tableId, String name) {
        if (name == null || name.isBlank()) {
            return Optional.empty();
        }
        Map<String, Column> byName = columns.computeIfAbsent(tableId, id -> {
            Map<String, Column> map = new HashMap<>();
            jdbc.sql("""
                            select id, name, coalesce(case when ai_status = 'APPROVED' then ai_description end,
                                                      db_comment, ai_description) as description
                            from bi_column where table_id = ?""")
                    .param(id)
                    .query((rs, i) -> new Column(rs.getLong("id"), rs.getString("name"), rs.getString("description")))
                    .list().forEach(c -> map.putIfAbsent(c.name().toLowerCase(Locale.ROOT), c));
            return map;
        });
        return Optional.ofNullable(byName.get(name.strip().replace("\"", "").toLowerCase(Locale.ROOT)));
    }
}
