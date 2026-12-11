package com.easybi.graph.sync;

import com.easybi.graph.GraphScope;
import com.easybi.graph.relationship.RelationshipModel.Relationship;
import com.easybi.graph.relationship.RelationshipModel.State;
import com.easybi.graph.relationship.RelationshipRepository;
import com.easybi.graph.sync.GraphModel.Edge;
import com.easybi.graph.sync.GraphModel.Edges;
import com.easybi.graph.sync.GraphModel.Fragment;
import com.easybi.graph.sync.GraphModel.Labels;
import com.easybi.graph.sync.GraphModel.Node;
import com.easybi.graph.sync.GraphModel.Uids;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Reads the graph out of the platform database, the system of record (KG-01, KG-02, KG-11). The Neo4j projection
 * and the Postgres fallback of lineage both use it, so they agree by construction.
 *
 * <ul>
 *   <li>{@link #catalog}: a connection's in-scope schemas, tables, views and columns, with CONTAINS_SCHEMA,
 *   CONTAINS_TABLE, HAS_COLUMN, REFERENCES (every relationship that is not rejected, with its state and method)
 *   and DERIVED_FROM (view → base object).</li>
 *   <li>{@link #content}: datasets, reports and dashboards with USED_BY_DATASET (table and column → dataset),
 *   USED_BY_REPORT (dataset → report), CONTAINS_VISUAL (dashboard → report) and DEPENDS_ON (dashboard →
 *   dataset). Reports and dashboards count with their latest and their published version.</li>
 * </ul>
 */
@Component
public class GraphSnapshotBuilder {

    public static final String CONTENT = "content";

    private final JdbcClient jdbc;
    private final GraphScope scope;
    private final RelationshipRepository relationships;

    public GraphSnapshotBuilder(JdbcClient jdbc, GraphScope scope, RelationshipRepository relationships) {
        this.jdbc = jdbc;
        this.scope = scope;
        this.relationships = relationships;
    }

    public static String catalogPartition(String connectionKey) {
        return "catalog-" + connectionKey;
    }

    /** The catalog partition of one connection; {@code withColumns} false leaves column nodes out. */
    public Fragment catalog(String connectionKey, boolean withColumns) {
        List<Node> nodes = new ArrayList<>();
        List<Edge> edges = new ArrayList<>();
        List<Long> schemaIds = scope.schemaIds(connectionKey);
        if (schemaIds.isEmpty()) {
            return Fragment.empty();
        }
        String db = Uids.database(connectionKey);
        Map<String, Object> dbProps = new LinkedHashMap<>();
        jdbc.sql("select id, name, type from data_connection where key = ?").param(connectionKey)
                .query(rs -> {
                    dbProps.put("id", rs.getLong("id"));
                    dbProps.put("name", rs.getString("name"));
                    dbProps.put("connectionType", rs.getString("type"));
                });
        dbProps.putIfAbsent("name", connectionKey);
        dbProps.put("key", connectionKey);
        nodes.add(node(db, Labels.DATABASE, dbProps));

        Map<Long, String> tableUids = new HashMap<>();
        jdbc.sql("select id, canonical_id, name from bi_schema where id in (:ids) order by name")
                .param("ids", schemaIds)
                .query(rs -> {
                    String uid = Uids.schema(rs.getString("canonical_id"));
                    nodes.add(node(uid, Labels.SCHEMA, props(rs.getLong("id"), rs.getString("name"),
                            "canonicalId", rs.getString("canonical_id"), "connectionKey", connectionKey)));
                    edges.add(new Edge(Edges.CONTAINS_SCHEMA, db, uid));
                });
        jdbc.sql("""
                        select t.id, t.canonical_id, t.name, t.object_type, t.row_estimate, s.name as schema_name,
                               s.canonical_id as schema_canonical_id
                        from bi_table t join bi_schema s on s.id = t.schema_id
                        where t.schema_id in (:ids) and t.status = 'ACTIVE' order by s.name, t.name""")
                .param("ids", schemaIds)
                .query(rs -> {
                    String uid = Uids.table(rs.getString("canonical_id"));
                    boolean view = rs.getString("object_type").contains("VIEW");
                    Map<String, Object> p = props(rs.getLong("id"), rs.getString("name"), "canonicalId",
                            rs.getString("canonical_id"), "schema", rs.getString("schema_name"));
                    p.put("objectType", rs.getString("object_type"));
                    p.put("connectionKey", connectionKey);
                    Long rows = nullableLong(rs, "row_estimate");
                    if (rows != null) {
                        p.put("rowEstimate", rows);
                    }
                    nodes.add(node(uid, view ? Labels.VIEW : Labels.TABLE, p));
                    edges.add(new Edge(Edges.CONTAINS_TABLE, Uids.schema(rs.getString("schema_canonical_id")), uid));
                    tableUids.put(rs.getLong("id"), uid);
                });
        if (withColumns) {
            jdbc.sql("""
                            select c.id, c.canonical_id, c.name, c.data_type, c.ordinal, c.table_id from bi_column c
                            join bi_table t on t.id = c.table_id
                            where t.schema_id in (:ids) and t.status = 'ACTIVE' order by c.table_id, c.ordinal""")
                    .param("ids", schemaIds)
                    .query(rs -> {
                        String uid = Uids.column(rs.getString("canonical_id"));
                        Map<String, Object> p = props(rs.getLong("id"), rs.getString("name"), "canonicalId",
                                rs.getString("canonical_id"), "dataType", rs.getString("data_type"));
                        p.put("tableId", rs.getLong("table_id"));
                        p.put("ordinal", rs.getInt("ordinal"));
                        nodes.add(node(uid, Labels.COLUMN, p));
                        edges.add(new Edge(Edges.HAS_COLUMN, tableUids.get(rs.getLong("table_id")), uid));
                    });
        }
        for (Relationship r : relationships.ofConnection(connectionKey)) {
            if (r.state() == State.REJECTED || !r.active()) {
                continue;
            }
            edges.add(referenceEdge(r));
        }
        jdbc.sql("""
                        select d.view_canonical_id, d.base_canonical_id from bi_view_dependency d
                        join bi_table v on v.id = d.view_table_id and v.status = 'ACTIVE'
                        join bi_table b on b.id = d.base_table_id and b.status = 'ACTIVE'
                        where d.source_id = ? order by d.id""")
                .param(connectionKey)
                .query(rs -> {
                    edges.add(new Edge(Edges.DERIVED_FROM, Uids.table(rs.getString("view_canonical_id")),
                            Uids.table(rs.getString("base_canonical_id")), null, Map.of("state", "VERIFIED",
                                    "method", "VIEW_LINEAGE")));
                });
        return new Fragment(nodes, edges);
    }

    /** A REFERENCES edge from the source (referencing) table to the target table, carrying the whole provenance. */
    public static Edge referenceEdge(Relationship r) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("relationshipId", r.id());
        p.put("key", r.key());
        p.put("state", r.state().name());
        p.put("method", r.method().name());
        p.put("confidence", r.confidence());
        p.put("cardinality", r.cardinality().name());
        p.put("sourceColumns", r.source().columns());
        p.put("targetColumns", r.target().columns());
        return new Edge(Edges.REFERENCES, Uids.table(r.source().canonicalId()), Uids.table(r.target().canonicalId()),
                "rel:" + r.id(), p);
    }

    /** Datasets, reports and dashboards, and how they use tables, columns and each other. */
    public Fragment content() {
        List<Node> nodes = new ArrayList<>();
        Set<Edge> edges = new LinkedHashSet<>();
        jdbc.sql("select id, name, workspace_id, status from bi_dataset order by id")
                .query(rs -> {
                    Map<String, Object> p = props(rs.getLong("id"), rs.getString("name"), "status",
                            rs.getString("status"), "workspaceId", rs.getLong("workspace_id"));
                    nodes.add(node(Uids.dataset(rs.getLong("id")), Labels.DATASET, p));
                });
        jdbc.sql("""
                        select dt.dataset_id, t.canonical_id, dt.alias, dt.parent_columns, dt.child_columns,
                               pt.canonical_id as parent_canonical_id
                        from bi_dataset_table dt join bi_table t on t.id = dt.table_id
                        left join bi_dataset_table p on p.dataset_id = dt.dataset_id and p.alias = dt.parent_alias
                        left join bi_table pt on pt.id = p.table_id
                        order by dt.dataset_id, dt.ordinal""")
                .query(rs -> {
                    String dataset = Uids.dataset(rs.getLong("dataset_id"));
                    String canonical = rs.getString("canonical_id");
                    edges.add(new Edge(Edges.USED_BY_DATASET, Uids.table(canonical), dataset));
                    for (String c : RelationshipRepository.textArray(rs, "child_columns")) {
                        edges.add(new Edge(Edges.USED_BY_DATASET, Uids.column(canonical + "/" + c), dataset));
                    }
                    String parent = rs.getString("parent_canonical_id");
                    for (String c : parent == null ? List.<String>of()
                            : RelationshipRepository.textArray(rs, "parent_columns")) {
                        edges.add(new Edge(Edges.USED_BY_DATASET, Uids.column(parent + "/" + c), dataset));
                    }
                });
        jdbc.sql("""
                        select f.dataset_id, t.canonical_id, f.column_name from bi_dataset_field f
                        join bi_dataset_table dt on dt.dataset_id = f.dataset_id and dt.alias = f.table_alias
                        join bi_table t on t.id = dt.table_id order by f.dataset_id, f.ordinal""")
                .query(rs -> {
                    edges.add(new Edge(Edges.USED_BY_DATASET,
                            Uids.column(rs.getString("canonical_id") + "/" + rs.getString("column_name")),
                            Uids.dataset(rs.getLong("dataset_id"))));
                });
        jdbc.sql("""
                        select r.id, r.workspace_id, coalesce(lv.name, r.name) as name,
                               r.published_version_id is not null as published, lv.dataset_id as latest_dataset,
                               pv.dataset_id as published_dataset
                        from bi_report r left join bi_report_version lv on lv.id = r.latest_version_id
                        left join bi_report_version pv on pv.id = r.published_version_id order by r.id""")
                .query(rs -> {
                    String report = Uids.report(rs.getLong("id"));
                    nodes.add(node(report, Labels.REPORT, props(rs.getLong("id"), rs.getString("name"),
                            "published", rs.getBoolean("published"), "workspaceId", rs.getLong("workspace_id"))));
                    for (String column : List.of("latest_dataset", "published_dataset")) {
                        Long dataset = nullableLong(rs, column);
                        if (dataset != null) {
                            edges.add(new Edge(Edges.USED_BY_REPORT, Uids.dataset(dataset), report));
                        }
                    }
                });
        Map<Long, Set<Long>> reportDatasets = new HashMap<>();
        jdbc.sql("""
                        select r.id, v.dataset_id from bi_report r join bi_report_version v
                        on v.id in (r.latest_version_id, r.published_version_id)""")
                .query(rs -> {
                    reportDatasets.computeIfAbsent(rs.getLong("id"), k -> new LinkedHashSet<>())
                            .add(rs.getLong("dataset_id"));
                });
        jdbc.sql("""
                        select d.id, d.workspace_id, coalesce(lv.name, d.name) as name,
                               d.published_version_id is not null as published
                        from bi_dashboard d left join bi_dashboard_version lv on lv.id = d.latest_version_id
                        order by d.id""")
                .query(rs -> {
                    nodes.add(node(Uids.dashboard(rs.getLong("id")), Labels.DASHBOARD, props(rs.getLong("id"),
                            rs.getString("name"), "published", rs.getBoolean("published"),
                            "workspaceId", rs.getLong("workspace_id"))));
                });
        jdbc.sql("""
                        select distinct d.id, (tile ->> 'reportId')::bigint as report_id
                        from bi_dashboard d
                        join bi_dashboard_version v on v.id in (d.latest_version_id, d.published_version_id)
                        cross join lateral jsonb_array_elements(coalesce(v.layout -> 'tiles', '[]'::jsonb)) tile
                        where tile ->> 'type' = 'REPORT' and tile ->> 'reportId' is not null
                        order by d.id, report_id""")
                .query(rs -> {
                    String dashboard = Uids.dashboard(rs.getLong("id"));
                    long report = rs.getLong("report_id");
                    edges.add(new Edge(Edges.CONTAINS_VISUAL, dashboard, Uids.report(report)));
                    for (long dataset : reportDatasets.getOrDefault(report, Set.of())) {
                        edges.add(new Edge(Edges.DEPENDS_ON, dashboard, Uids.dataset(dataset)));
                    }
                });
        return new Fragment(nodes, new ArrayList<>(edges));
    }

    private static Node node(String uid, String label, Map<String, Object> properties) {
        return new Node(uid, label, properties);
    }

    private static Map<String, Object> props(long id, String name, String k1, Object v1, String k2, Object v2) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("id", id);
        p.put("name", name);
        p.put(k1, v1);
        p.put(k2, v2);
        return p;
    }

    private static Long nullableLong(ResultSet rs, String column) throws SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : value;
    }
}
