package com.easybi.graph;

import com.easybi.SemanticTestSupport;
import com.easybi.catalog.scan.ScanService.ScanType;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Neo4j configured but unreachable: the application starts, scans and datasets work, join paths and lineage fall
 * back to the platform database, and the endpoints that need Neo4j answer 503 with a clear problem detail.
 */
@TestPropertySource(properties = "easybi.graph.uri=bolt://127.0.0.1:1")
class GraphUnavailableIT extends SemanticTestSupport {

    @Test
    void graphEndpointsDegradeAndEverythingElseWorks() {
        long scan = scans.runScanNow(ScanType.FULL, "test");
        assertThat(scan).isPositive();

        JsonNode status = body(get(admin, "/api/graph/status"), 200);
        assertThat(status.get("enabled").asBoolean()).isTrue();
        assertThat(status.get("available").asBoolean()).isFalse();
        assertThat(status.get("error").asString()).isNotBlank().doesNotContain("password");
        assertThat(status.path("counts").isNull() || status.path("counts").isMissingNode()).isTrue();
        assertThat(status.get("recentFailures").size()).isPositive();
        assertThat(status.get("recentFailures").get(0).get("status").asString()).isEqualTo("FAILED");

        long customer = tableId("sales", "customer");
        JsonNode unavailable = body(get(admin, "/api/graph/neighbourhood?type=TABLE&id=" + customer), 503);
        assertThat(unavailable.get("title").asString()).isEqualTo("Graph unavailable");
        assertThat(unavailable.get("detail").asString()).contains("graph database is unavailable");
        assertThat(post(admin, "/api/graph/sync", Map.of())).hasStatus(503);

        JsonNode path = body(get(admin, "/api/graph/join-path?from=" + tableId("sales", "sales_order") + "&to="
                + tableId("inventory", "product")), 200);
        assertThat(path.get("source").asString()).isEqualTo("POSTGRES");
        assertThat(path.get("path").get("hops")).hasSize(2);
        JsonNode impact = body(get(admin, "/api/graph/impact?type=TABLE&id=" + customer), 200);
        assertThat(impact.get("source").asString()).isEqualTo("POSTGRES");
        assertThat(impact.get("views").toString()).contains("customer_revenue");

        long dataset = createDataset(admin, ordersDataset("LEFT"));
        assertThat(post(admin, "/api/datasets/" + dataset + "/publish", Map.of())).hasStatus(204);
        assertThat(body(get(admin, "/api/relationships?tableId=" + customer), 200).get("total").asLong())
                .isPositive();
    }
}
