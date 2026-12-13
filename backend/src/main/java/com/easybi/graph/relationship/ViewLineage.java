package com.easybi.graph.relationship;

import com.easybi.catalog.scan.CanonicalIds;
import com.easybi.catalog.scan.FailedObjects;
import com.easybi.catalog.scan.SourceSnapshot.IssueObjectType;
import com.easybi.catalog.scan.SourceSnapshot.IssueStage;
import com.easybi.catalog.scan.SourceSnapshot.ObjectIssue;
import com.easybi.connection.SourceHandle;
import com.easybi.connection.SourceRegistry;
import com.easybi.graph.GraphScope;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * View → base object lineage read from each engine's own dependency metadata, never by parsing SQL (META-07, KG-11):
 * {@code pg_depend} on PostgreSQL, {@code information_schema.VIEW_TABLE_USAGE} on MySQL 8 and
 * {@code sys.sql_expression_dependencies} on SQL Server. Only views in the graph scope are read. A view whose
 * dependencies cannot be read is recorded as a failed object (stage VIEW_LINEAGE).
 */
@Service
public class ViewLineage {

    private static final Logger log = LoggerFactory.getLogger(ViewLineage.class);

    /** Oracle: views depending on tables or views, from ALL_DEPENDENCIES (what the account can see). */
    static final String ORACLE = " " + """
            select d.owner as view_schema, d.name as view_name, d.referenced_owner as base_schema,
                   d.referenced_name as base_name
            from all_dependencies d
            where d.type = 'VIEW' and d.referenced_type in ('TABLE', 'VIEW')
            order by 1, 2, 3, 4""";

    static final String POSTGRES = """
            select distinct vn.nspname as view_schema, v.relname as view_name,
                   bn.nspname as base_schema, b.relname as base_name
            from pg_depend d
            join pg_rewrite r on r.oid = d.objid
            join pg_class v on v.oid = r.ev_class
            join pg_namespace vn on vn.oid = v.relnamespace
            join pg_class b on b.oid = d.refobjid
            join pg_namespace bn on bn.oid = b.relnamespace
            where d.classid = 'pg_rewrite'::regclass and d.refclassid = 'pg_class'::regclass
              and v.relkind in ('v', 'm') and b.oid <> v.oid and b.relkind in ('r', 'p', 'v', 'm', 'f')""";

    static final String MYSQL = """
            select distinct view_schema as view_schema, view_name as view_name, table_schema as base_schema,
                   table_name as base_name
            from information_schema.view_table_usage""";

    static final String SQLSERVER = """
            select distinct s.name as view_schema, v.name as view_name,
                   coalesce(d.referenced_schema_name, s.name) as base_schema, d.referenced_entity_name as base_name
            from sys.sql_expression_dependencies d
            join sys.views v on v.object_id = d.referencing_id
            join sys.schemas s on s.schema_id = v.schema_id
            where d.referenced_database_name is null and d.referenced_server_name is null
              and d.referenced_entity_name is not null""";

    public record Dependency(String viewSchema, String viewName, String baseSchema, String baseName) {
    }

    /** {@code failed}: in-scope views whose dependencies could not be read. */
    public record Result(int dependencies, int added, int removed, int failed) {
    }

    private final JdbcClient jdbc;
    private final SourceRegistry sources;
    private final GraphScope scope;
    private final FailedObjects failedObjects;

    public ViewLineage(JdbcClient jdbc, SourceRegistry sources, GraphScope scope, FailedObjects failedObjects) {
        this.jdbc = jdbc;
        this.sources = sources;
        this.scope = scope;
        this.failedObjects = failedObjects;
    }

    private record ScopeView(long id, String canonicalId, String schema, String name) {
    }

    @Transactional
    public Result refresh(String connectionKey, long scanJobId) {
        List<Long> schemaIds = scope.schemaIds(connectionKey);
        if (schemaIds.isEmpty()) {
            return new Result(0, 0, 0, 0);
        }
        Map<String, ScopeView> views = new HashMap<>();
        jdbc.sql("""
                        select t.id, t.canonical_id, s.name as schema_name, t.name from bi_table t
                        join bi_schema s on s.id = t.schema_id
                        where t.schema_id in (:ids) and t.status = 'ACTIVE'
                          and t.object_type in ('VIEW', 'MATERIALIZED_VIEW')""")
                .param("ids", schemaIds)
                .query(rs -> {
                    views.put(rs.getString("canonical_id"), new ScopeView(rs.getLong("id"),
                            rs.getString("canonical_id"), rs.getString("schema_name"), rs.getString("name")));
                });
        if (views.isEmpty()) {
            return new Result(0, 0, removeMissing(connectionKey, views.keySet(), Set.of()), 0);
        }
        List<Dependency> read;
        try {
            read = read(sources.forKey(connectionKey));
        } catch (RuntimeException e) {
            String reason = "View dependencies could not be read: " + SourceRegistry.safeMessage(e, Map.of());
            log.warn("View lineage of '{}' failed: {}", connectionKey, reason);
            List<ObjectIssue> issues = views.values().stream().map(v -> new ObjectIssue(v.schema(), v.name(),
                    IssueObjectType.VIEW, IssueStage.VIEW_LINEAGE, reason)).toList();
            failedObjects.record(connectionKey, scanJobId, issues, Set.of(IssueStage.VIEW_LINEAGE), null);
            return new Result(0, 0, 0, issues.size());
        }
        Set<String> seen = new HashSet<>();
        int added = 0;
        for (Dependency d : read) {
            String view = CanonicalIds.table(connectionKey, d.viewSchema(), d.viewName());
            ScopeView v = views.get(view);
            if (v == null) {
                continue;
            }
            String base = CanonicalIds.table(connectionKey, d.baseSchema(), d.baseName());
            seen.add(view + "\u0000" + base);
            Long baseId = jdbc.sql("select id from bi_table where canonical_id = ?").param(base)
                    .query(Long.class).optional().orElse(null);
            int inserted = jdbc.sql("""
                            insert into bi_view_dependency (source_id, view_table_id, view_canonical_id, base_table_id,
                                                            base_canonical_id, last_seen_scan)
                            values (?, ?, ?, ?, ?, ?)
                            on conflict (view_canonical_id, base_canonical_id) do update set
                                view_table_id = excluded.view_table_id, base_table_id = excluded.base_table_id,
                                last_seen_scan = excluded.last_seen_scan, updated_at = now()
                            returning (xmax = 0) as inserted""")
                    .params(connectionKey, v.id(), view, baseId, base, scanJobId)
                    .query(Boolean.class).single() ? 1 : 0;
            added += inserted;
        }
        int removed = removeMissing(connectionKey, views.keySet(), seen);
        failedObjects.record(connectionKey, scanJobId, List.of(), Set.of(IssueStage.VIEW_LINEAGE),
                new ArrayList<>(views.keySet()));
        return new Result(seen.size(), added, removed, 0);
    }

    /** Dependencies of in-scope views of the connection that the source no longer reports. */
    private int removeMissing(String connectionKey, Set<String> scopeViews, Set<String> seen) {
        List<Long> stale = new ArrayList<>();
        List<String[]> rows = jdbc.sql("""
                        select d.id, d.view_canonical_id, d.base_canonical_id, coalesce(t.status, 'REMOVED') as status
                        from bi_view_dependency d left join bi_table t on t.id = d.view_table_id
                        where d.source_id = ?""")
                .param(connectionKey)
                .query((rs, i) -> new String[] {rs.getString("id"), rs.getString("view_canonical_id"),
                        rs.getString("base_canonical_id"), rs.getString("status")})
                .list();
        for (String[] row : rows) {
            boolean decided = scopeViews.contains(row[1]) || !"ACTIVE".equals(row[3]);
            if (decided && !seen.contains(row[1] + "\u0000" + row[2])) {
                stale.add(Long.parseLong(row[0]));
            }
        }
        if (!stale.isEmpty()) {
            jdbc.sql("delete from bi_view_dependency where id in (:ids)").param("ids", stale).update();
        }
        return stale.size();
    }

    /** Reads the engine's dependency metadata, keeping only in-scope views. */
    List<Dependency> read(SourceHandle source) {
        String sql = switch (source.type()) {
            case "MYSQL" -> MYSQL;
            case "SQLSERVER" -> SQLSERVER;
            case "ORACLE" -> ORACLE;
            // No dependency metadata a read-only account can read: views keep their lineage from the scan only.
            case "REDSHIFT", "SNOWFLAKE" -> null;
            default -> POSTGRES;
        };
        if (sql == null) {
            return List.of();
        }
        return source.jdbc().sql(sql)
                .query((rs, i) -> new Dependency(rs.getString("view_schema"), rs.getString("view_name"),
                        rs.getString("base_schema"), rs.getString("base_name")))
                .list().stream().filter(d -> scope.accepts(d.viewSchema())).toList();
    }
}
