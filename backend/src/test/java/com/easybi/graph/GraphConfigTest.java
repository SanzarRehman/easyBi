package com.easybi.graph;

import com.easybi.graph.neo4j.Neo4jGateway;
import com.easybi.graph.sync.GraphModel.Edge;
import com.easybi.graph.sync.GraphModel.Fragment;
import com.easybi.graph.sync.GraphModel.Node;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GraphConfigTest {

    @Test
    void propertiesHaveSafeDefaultsAndBounds() {
        GraphProperties blank = new GraphProperties(" ", " ", "", null, null, null, null, 5L);
        assertThat(blank.enabled()).isFalse();
        assertThat(blank.username()).isNull();
        assertThat(blank.database()).isEqualTo("neo4j");
        assertThat(blank.scope().schemas()).isEmpty();
        assertThat(blank.sync().batchSize()).isEqualTo(500);
        assertThat(blank.sync().healthCacheSeconds()).isEqualTo(15);
        assertThat(blank.inference().maxTables()).isEqualTo(2000);
        assertThat(blank.contentPollMillis()).isEqualTo(60_000L);

        GraphProperties set = new GraphProperties(" bolt://h:7687 ", "neo4j", "pw", " other ",
                new GraphProperties.Scope(List.of(" sales ", "", "bpa_%")),
                new GraphProperties.Sync(0, 999, -1, 99_999), new GraphProperties.Inference(0, -5, 2.0), 2000L);
        assertThat(set.enabled()).isTrue();
        assertThat(set.uri()).isEqualTo("bolt://h:7687");
        assertThat(set.database()).isEqualTo("other");
        assertThat(set.scope().schemas()).containsExactly("sales", "bpa_%");
        assertThat(set.sync().batchSize()).isEqualTo(1);
        assertThat(set.sync().connectTimeoutSeconds()).isEqualTo(120);
        assertThat(set.sync().queryTimeoutSeconds()).isEqualTo(1);
        assertThat(set.sync().healthCacheSeconds()).isEqualTo(3600);
        assertThat(set.inference().maxTables()).isEqualTo(1);
        assertThat(set.inference().maxCandidates()).isZero();
        assertThat(set.inference().minConfidence()).isEqualTo(0.95);
        assertThat(blank.inference().minConfidence()).isEqualTo(0.5);
        assertThat(set.contentPollMillis()).isEqualTo(2000L);
    }

    @Test
    void scopeUsesLikePatterns() {
        GraphScope scope = new GraphScope(new GraphProperties(null, null, null, null,
                new GraphProperties.Scope(List.of("bpa_final_1", "graph%")), null, null, null), null);
        assertThat(scope.accepts("bpa_final_1")).isTrue();
        assertThat(scope.accepts("graphfx")).isTrue();
        assertThat(scope.accepts("bpa_final_2")).isFalse();
        assertThat(scope.accepts(null)).isFalse();
        assertThat(scope.patterns()).hasSize(2);
        GraphScope everything = new GraphScope(new GraphProperties(null, null, null, null, null, null, null, null),
                null);
        assertThat(everything.accepts("anything")).isTrue();
    }

    @Test
    void aDisabledGatewayExplainsItself() {
        Neo4jGateway off = new Neo4jGateway(new GraphProperties(null, null, null, null, null, null, null, null));
        assertThat(off.enabled()).isFalse();
        assertThat(off.usable()).isFalse();
        assertThat(off.health().enabled()).isFalse();
        assertThatThrownBy(off::requireAvailable).isInstanceOf(GraphUnavailableException.class)
                .hasMessageContaining("not configured");
        off.destroy();

        Neo4jGateway invalid = new Neo4jGateway(new GraphProperties("nonsense://x", "u", "secret-pw", null, null,
                null, null, null));
        assertThat(invalid.usable()).isFalse();
        assertThatThrownBy(invalid::requireAvailable).isInstanceOf(GraphUnavailableException.class)
                .hasMessageNotContaining("secret-pw");
        invalid.destroy();
    }

    @Test
    void graphModelValidatesLabelsAndTypes() {
        Node node = new Node("table:x", "Table", Map.of("name", "x"));
        assertThat(node.properties()).containsEntry("name", "x");
        assertThat(new Node("a", "Dataset", null).properties()).isEmpty();
        assertThatThrownBy(() -> new Node("", "Table", null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Node("a", "Table`) DETACH DELETE n //", null))
                .isInstanceOf(IllegalArgumentException.class);
        Edge edge = new Edge("REFERENCES", "a", "b");
        assertThat(edge.uid()).isEqualTo("a|b");
        assertThatThrownBy(() -> new Edge("bad-type", "a", "b")).isInstanceOf(IllegalArgumentException.class);
        assertThat(Fragment.empty().nodes()).isEmpty();
    }
}
