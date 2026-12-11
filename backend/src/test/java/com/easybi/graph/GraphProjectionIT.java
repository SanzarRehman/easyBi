package com.easybi.graph;

import com.easybi.graph.neo4j.Neo4jGateway;
import com.easybi.graph.query.GraphApi.JoinPath;
import com.easybi.graph.query.GraphApi.JoinPathResult;
import com.easybi.graph.query.GraphApi.LineageResult;
import com.easybi.graph.query.GraphApi.NodeView;
import com.easybi.graph.query.GraphApi.ObjectType;
import com.easybi.graph.query.GraphApi.Source;
import com.easybi.graph.query.JoinPathService;
import com.easybi.graph.query.LineageService;
import com.easybi.graph.sync.ContentWatcher;
import com.easybi.graph.sync.GraphSyncService;
import com.easybi.identity.AppUser;
import com.easybi.identity.Role;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.neo4j.driver.Values;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpSession;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The Neo4j projection against a real Neo4j: what is projected (and what is not), idempotent rebuilds, join paths
 * and lineage that agree with the Postgres fallback, visibility filtering and the graph status API.
 */
class GraphProjectionIT extends GraphTestSupport {

    @Autowired
    Neo4jGateway neo4j;

    @Autowired
    GraphSyncService sync;

    @Autowired
    JoinPathService joinPaths;

    @Autowired
    LineageService lineage;

    @Autowired
    ContentWatcher contentWatcher;

    @Override
    protected List<String> fixtureSchemas() {
        return List.of("graphproj", "outgraph");
    }

    @Override
    protected String fixtureSql() {
        return """
                create schema graphproj;
                create table graphproj.customer (id int primary key, name varchar(50), segment varchar(10));
                create table graphproj.invoice (id int primary key, customer_id int, amount numeric(10, 2));
                create table graphproj.payment (id int primary key,
                    invoice_id int not null references graphproj.invoice (id), paid numeric(10, 2));
                create view graphproj.customer_invoices as
                    select c.name, i.amount from graphproj.customer c join graphproj.invoice i on i.customer_id = c.id;
                insert into graphproj.customer values (1, 'Ann', 'A'), (2, 'Bob', 'B');
                create schema outgraph;
                create table outgraph.thing (id int primary key, parent_id int references outgraph.thing (id));
                """;
    }

    private String canonical(String schema, String table) {
        return platform.sql("select canonical_id from bi_table where id = ?").param(tableId(schema, table))
                .query(String.class).single();
    }

    private long neo4jCount(String cypher, Object... params) {
        return neo4j.read(tx -> tx.run(cypher, Values.parameters(params)).single().get(0).asLong());
    }

    @Test
    void theCatalogIsProjectedIdempotentlyAndOnlyInScope() {
        sync.rebuildNow("test");
        String payment = "table:" + canonical("graphproj", "payment");
        String invoice = "table:" + canonical("graphproj", "invoice");
        String view = "table:" + canonical("graphproj", "customer_invoices");
        assertThat(neo4jCount("match (:Table {uid: $a})-[r:REFERENCES]->(:Table {uid: $b}) "
                + "where r.state = 'VERIFIED' and r.method = 'DATABASE_CONSTRAINT' return count(r)",
                "a", payment, "b", invoice)).isEqualTo(1);
        assertThat(neo4jCount("match (:Table {uid: $a})-[r:REFERENCES]-(:Table {uid: $b}) return count(r)",
                "a", invoice, "b", "table:" + canonical("graphproj", "customer")))
                .as("the pending candidate is projected too, marked by its state").isEqualTo(1);
        assertThat(neo4jCount("match (:View {uid: $v})-[r:DERIVED_FROM]->(t:Table) return count(t)", "v", view))
                .isEqualTo(2);
        assertThat(neo4jCount("match (:Table {uid: $t})-[:HAS_COLUMN]->(c:Column) return count(c)", "t", payment))
                .isEqualTo(3);
        assertThat(neo4jCount("match (n:Entity {uid: $u}) return count(n)", "u",
                "table:" + canonical("outgraph", "thing"))).as("outside the scope").isZero();
        assertThat(neo4jCount("match (n:Entity) where n.uid starts with $p return count(n)", "p",
                "schema:" + canonicalSchema("hr"))).isZero();

        long nodes = neo4jCount("match (n:Entity) return count(n)");
        long edges = neo4jCount("match ()-[r]->() return count(r)");
        long second = sync.rebuildNow("test");
        assertThat(neo4jCount("match (n:Entity) return count(n)")).isEqualTo(nodes);
        assertThat(neo4jCount("match ()-[r]->() return count(r)")).isEqualTo(edges);
        JsonNode job = body(get(admin, "/api/graph/syncs/" + second), 200);
        assertThat(job.get("status").asString()).isEqualTo("SUCCEEDED");
        assertThat(job.get("nodesRemoved").asInt()).isZero();
        assertThat(job.get("edgesRemoved").asInt()).isZero();
        assertThat(sync.syncConnection("test", "test")).isPresent();
        assertThat(neo4jCount("match (n:Entity) return count(n)")).isEqualTo(nodes);

        // A table that disappears from the source disappears from the graph.
        sourceFixture.execute("create table graphproj.temp_thing (id int primary key)");
        scans.runScanNow(com.easybi.catalog.scan.ScanService.ScanType.INCREMENTAL, "test");
        String temp = "table:" + canonical("graphproj", "temp_thing");
        assertThat(neo4jCount("match (n:Entity {uid: $u}) return count(n)", "u", temp)).isEqualTo(1);
        sourceFixture.execute("drop table graphproj.temp_thing");
        scans.runScanNow(com.easybi.catalog.scan.ScanService.ScanType.INCREMENTAL, "test");
        assertThat(neo4jCount("match (n:Entity {uid: $u}) return count(n)", "u", temp)).isZero();
    }

    @Test
    void joinPathsAgreeWithTheFallbackAndFlagAmbiguity() {
        sync.rebuildNow("test");
        long order = tableId("sales", "sales_order");
        long product = tableId("inventory", "product");
        JsonNode viaApi = body(get(admin, "/api/graph/join-path?from=" + order + "&to=" + product), 200);
        assertThat(viaApi.get("found").asBoolean()).isTrue();
        assertThat(viaApi.get("source").asString()).isEqualTo("NEO4J");
        assertThat(viaApi.get("ambiguous").asBoolean()).isFalse();
        JsonNode hops = viaApi.get("path").get("hops");
        assertThat(hops).hasSize(2);
        assertThat(hops.get(0).get("toTable").asString()).isEqualTo("sales.order_line");
        assertThat(hops.get(0).get("cardinality").asString()).isEqualTo("ONE_TO_MANY");
        assertThat(hops.get(1).get("toTableId").asLong()).isEqualTo(product);
        assertThat(hops.get(1).get("cardinality").asString()).isEqualTo("MANY_TO_ONE");
        assertSame(joinPaths.find(order, product, false, true), joinPaths.find(order, product, false, false));

        long transfer = tableId("inventory", "transfer");
        long warehouse = tableId("inventory", "warehouse");
        JoinPathResult two = joinPaths.find(transfer, warehouse, false, true);
        assertThat(two.source()).isEqualTo(Source.NEO4J);
        assertThat(two.ambiguous()).isTrue();
        assertThat(two.alternatives()).hasSize(1);
        assertSame(two, joinPaths.find(transfer, warehouse, false, false));

        long invoice = tableId("graphproj", "invoice");
        long customer = tableId("graphproj", "customer");
        JoinPathResult verifiedOnly = joinPaths.find(invoice, customer, false, true);
        assertThat(verifiedOnly.found()).isFalse();
        assertThat(verifiedOnly.path()).isNull();
        JsonNode pending = body(get(admin, "/api/graph/join-path?from=" + invoice + "&to=" + customer
                + "&includePending=true"), 200);
        assertThat(pending.get("found").asBoolean()).isTrue();
        assertThat(pending.get("includesPending").asBoolean()).isTrue();
        assertThat(pending.get("path").get("verified").asBoolean()).isFalse();
        assertThat(pending.get("path").get("hops").get(0).get("state").asString()).isEqualTo("PENDING_REVIEW");
        assertSame(joinPaths.find(invoice, customer, true, true), joinPaths.find(invoice, customer, true, false));

        assertThat(get(admin, "/api/graph/join-path?from=" + order + "&to=" + order)).hasStatus(400);
        assertThat(get(admin, "/api/graph/join-path?from=" + order + "&to=99999999")).hasStatus(404);
        assertThat(get(member(null, "VIEWER"), "/api/graph/join-path?from=" + order + "&to=" + product))
                .hasStatus(403);
    }

    private static void assertSame(JoinPathResult neo4jResult, JoinPathResult fallback) {
        assertThat(fallback.source()).isEqualTo(Source.POSTGRES);
        assertThat(neo4jResult.found()).isEqualTo(fallback.found());
        assertThat(neo4jResult.ambiguous()).isEqualTo(fallback.ambiguous());
        assertThat(ids(neo4jResult.path())).isEqualTo(ids(fallback.path()));
        assertThat(neo4jResult.alternatives().stream().map(GraphProjectionIT::ids).toList())
                .isEqualTo(fallback.alternatives().stream().map(GraphProjectionIT::ids).toList());
    }

    private static List<Long> ids(JoinPath path) {
        return path == null ? List.of() : path.hops().stream().map(h -> h.relationshipId()).toList();
    }

    @Test
    void lineageAndImpactShowOnlyWhatTheCallerMaySee() {
        long customer = tableId("graphproj", "customer");
        long published = createDataset(admin, Map.of("workspaceId", workspace, "name", unique("Customers"),
                "tables", List.of(Map.of("alias", "customer", "tableId", customer))));
        assertThat(post(admin, "/api/datasets/" + published + "/publish", Map.of())).hasStatus(204);
        long draft = createDataset(admin, Map.of("workspaceId", workspace, "name", unique("Draft"),
                "tables", List.of(Map.of("alias", "customer", "tableId", customer))));
        Map<String, Object> kpi = new HashMap<>(report(workspace, published, unique("Count"), "KPI"));
        kpi.put("query", Map.of("measures", List.of(Map.of("aggregation", "COUNT"))));
        long report = publishedReport(kpi);
        long dashboard = id(post(admin, "/api/dashboards", Map.of("workspaceId", workspace, "name",
                unique("Board"), "filters", List.of(), "layout", Map.of("tiles", List.of(Map.of("id", "a",
                        "type", "REPORT", "reportId", report, "x", 0, "y", 0, "w", 6, "h", 4))))), 201);
        assertThat(post(admin, "/api/dashboards/" + dashboard + "/publish", Map.of())).hasStatus(204);
        assertThat(contentWatcher.check()).as("content changed: synced").isTrue();
        assertThat(contentWatcher.check()).as("nothing changed since").isFalse();

        JsonNode impact = body(get(admin, "/api/graph/impact?type=TABLE&id=" + customer), 200);
        assertThat(impact.get("source").asString()).isEqualTo("NEO4J");
        assertThat(names(impact.get("views"))).contains("customer_invoices");
        assertThat(ids(impact.get("datasets"))).contains(published, draft);
        assertThat(ids(impact.get("reports"))).contains(report);
        assertThat(ids(impact.get("dashboards"))).contains(dashboard);

        AppUser adminUser = appUser(admin, Role.PLATFORM_ADMIN);
        assertThat(uids(lineage.impact(adminUser, ObjectType.TABLE, customer, false).datasets()))
                .isEqualTo(uids(lineage.impact(adminUser, ObjectType.TABLE, customer, true).datasets()));
        LineageResult boardNeo4j = lineage.lineage(adminUser, ObjectType.DASHBOARD, dashboard, 5, true);
        LineageResult boardFallback = lineage.lineage(adminUser, ObjectType.DASHBOARD, dashboard, 5, false);
        assertThat(boardNeo4j.source()).isEqualTo(Source.NEO4J);
        assertThat(boardFallback.source()).isEqualTo(Source.POSTGRES);
        assertThat(uids(boardNeo4j.upstream())).isEqualTo(uids(boardFallback.upstream()))
                .contains("report:" + report, "dataset:" + published,
                        "table:" + canonical("graphproj", "customer"));

        MockHttpSession viewer = member("VIEWER", "ANALYST");
        JsonNode seen = body(get(viewer, "/api/graph/impact?type=TABLE&id=" + customer), 200);
        assertThat(ids(seen.get("datasets"))).contains(published).doesNotContain(draft);
        assertThat(ids(seen.get("dashboards"))).contains(dashboard);
        MockHttpSession outsider = member(null, "ANALYST");
        JsonNode outside = body(get(outsider, "/api/graph/impact?type=TABLE&id=" + customer), 200);
        assertThat(names(outside.get("views"))).contains("customer_invoices");
        assertThat(ids(outside.get("datasets"))).doesNotContain(published, draft);
        assertThat(ids(outside.get("reports"))).doesNotContain(report);
        assertThat(get(outsider, "/api/graph/lineage?type=DATASET&id=" + published)).hasStatus(404);
        assertThat(get(viewer, "/api/graph/lineage?type=DATASET&id=" + draft)).hasStatus(404);

        long nameColumn = platform.sql("select id from bi_column where table_id = ? and name = 'name'")
                .param(customer).query(Long.class).single();
        JsonNode column = body(get(admin, "/api/graph/lineage?type=COLUMN&id=" + nameColumn), 200);
        assertThat(column.get("root").get("kind").asString()).isEqualTo("Column");
        assertThat(column.toString()).contains("table:" + canonical("graphproj", "customer"));
        JsonNode view = body(get(admin, "/api/graph/lineage?type=TABLE&id="
                + tableId("graphproj", "customer_invoices")), 200);
        assertThat(names(view.get("upstream"))).contains("customer", "invoice");
        assertThat(get(admin, "/api/graph/impact?type=DATASET&id=" + published)).hasStatus(400);
        assertThat(get(admin, "/api/graph/lineage?type=TABLE&id=" + tableId("hr", "Employee"))).hasStatus(404);
        assertThat(get(admin, "/api/graph/lineage?type=TABLE&id=" + customer + "&depth=11")).hasStatus(400);
    }

    @Test
    void neighbourhoodStatusAndManualSync() {
        sync.rebuildNow("test");
        long payment = tableId("graphproj", "payment");
        JsonNode around = body(get(admin, "/api/graph/neighbourhood?type=TABLE&id=" + payment + "&hops=1"), 200);
        assertThat(around.get("root").get("kind").asString()).isEqualTo("Table");
        Set<String> kinds = new java.util.HashSet<>();
        around.get("nodes").forEach(n -> kinds.add(n.get("kind").asString()));
        assertThat(kinds).contains("Column", "Schema", "Table");
        JsonNode capped = body(get(admin, "/api/graph/neighbourhood?uid=table:" + canonical("graphproj", "payment")
                + "&hops=2&limit=2"), 200);
        assertThat(capped.get("nodes").size()).isLessThanOrEqualTo(2);
        assertThat(capped.get("truncated").asBoolean()).isTrue();
        assertThat(get(admin, "/api/graph/neighbourhood")).hasStatus(400);
        assertThat(get(admin, "/api/graph/neighbourhood?type=TABLE&id=" + payment + "&hops=4")).hasStatus(400);

        JsonNode status = body(get(admin, "/api/graph/status"), 200);
        assertThat(status.get("enabled").asBoolean()).isTrue();
        assertThat(status.get("available").asBoolean()).isTrue();
        assertThat(status.get("counts").get("nodes").get("Table").asLong()).isPositive();
        assertThat(status.get("lastSuccessfulSync").get("status").asString()).isEqualTo("SUCCEEDED");
        assertThat(status.get("scopeSchemas").toString()).contains("graph%");
        assertThat(body(get(admin, "/api/graph/syncs?limit=5"), 200).size()).isBetween(1, 5);
        assertThat(get(admin, "/api/graph/syncs/99999999")).hasStatus(404);

        MockHttpSession analyst = member(null, "ANALYST");
        assertThat(post(analyst, "/api/graph/sync", Map.of())).hasStatus(403);
        assertThat(get(analyst, "/api/graph/status")).hasStatus(200);
        long started = id(post(admin, "/api/graph/sync", Map.of()), 202);
        assertThat(countAudit("GRAPH_REBUILD_STARTED", started)).isEqualTo(1);
        for (int i = 0; i < 200; i++) {
            String state = body(get(admin, "/api/graph/syncs/" + started), 200).get("status").asString();
            if (!"RUNNING".equals(state)) {
                assertThat(state).isEqualTo("SUCCEEDED");
                return;
            }
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
        throw new AssertionError("The rebuild did not finish");
    }

    private String canonicalSchema(String schema) {
        return platform.sql("select canonical_id from bi_schema where source_id = 'test' and name = ?").param(schema)
                .query(String.class).single();
    }

    private static List<Long> ids(JsonNode nodes) {
        List<Long> ids = new java.util.ArrayList<>();
        nodes.forEach(n -> ids.add(n.get("id").asLong()));
        return ids;
    }

    private static List<String> names(JsonNode nodes) {
        List<String> names = new java.util.ArrayList<>();
        nodes.forEach(n -> names.add(n.get("name").asString()));
        return names;
    }

    private static Set<String> uids(List<NodeView> nodes) {
        return nodes.stream().map(NodeView::uid).collect(Collectors.toSet());
    }
}
