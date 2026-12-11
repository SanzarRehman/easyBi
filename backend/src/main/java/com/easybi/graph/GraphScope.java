package com.easybi.graph;

import com.easybi.catalog.scan.SchemaFilter;
import java.util.List;
import java.util.Objects;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The narrow scope of the graph features: schemas whose name matches {@code easybi.graph.scope.schemas} (SQL LIKE
 * patterns; none = every schema). Graph sync, join inference, view lineage and profiling never touch anything else.
 */
@Component
public class GraphScope {

    private final List<String> patterns;
    private final SchemaFilter filter;
    private final JdbcClient jdbc;

    public GraphScope(GraphProperties properties, JdbcClient jdbc) {
        this.patterns = properties.scope().schemas();
        this.filter = new SchemaFilter(patterns, List.of());
        this.jdbc = jdbc;
    }

    public List<String> patterns() {
        return patterns;
    }

    public boolean accepts(String schemaName) {
        return schemaName != null && filter.accepts(schemaName);
    }

    /** Ids of the active catalog schemas of the connection that are in scope. */
    public List<Long> schemaIds(String connectionKey) {
        return jdbc.sql("select id, name from bi_schema where source_id = ? and status = 'ACTIVE' order by name")
                .param(connectionKey)
                .query((rs, i) -> accepts(rs.getString("name")) ? rs.getLong("id") : null)
                .list().stream().filter(Objects::nonNull).toList();
    }

    /** Whether the catalog table belongs to an in-scope schema. */
    public boolean containsTable(long tableId) {
        return jdbc.sql("select s.name from bi_table t join bi_schema s on s.id = t.schema_id where t.id = ?")
                .param(tableId).query(String.class).optional().map(this::accepts).orElse(false);
    }

    /** Keys of connections that have at least one active schema in scope. */
    public List<String> connectionKeys() {
        return jdbc.sql("select distinct source_id, name from bi_schema where status = 'ACTIVE'")
                .query((rs, i) -> accepts(rs.getString("name")) ? rs.getString("source_id") : null)
                .list().stream().filter(Objects::nonNull).distinct().sorted().toList();
    }
}
