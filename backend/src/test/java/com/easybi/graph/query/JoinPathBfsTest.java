package com.easybi.graph.query;

import com.easybi.graph.relationship.RelationshipModel.Cardinality;
import com.easybi.graph.relationship.RelationshipModel.Endpoint;
import com.easybi.graph.relationship.RelationshipModel.Method;
import com.easybi.graph.relationship.RelationshipModel.Relationship;
import com.easybi.graph.relationship.RelationshipModel.State;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class JoinPathBfsTest {

    private static Relationship rel(long id, long from, long to) {
        Endpoint a = new Endpoint(from, "c" + from, "s", "t" + from, List.of("x"), true);
        Endpoint b = new Endpoint(to, "c" + to, "s", "t" + to, List.of("id"), true);
        return new Relationship(id, "rel." + id, "test", a, b, Cardinality.MANY_TO_ONE, Method.DATABASE_CONSTRAINT,
                1.0, State.VERIFIED, null, null, null, null, null, null, null, null);
    }

    private static Map<Long, Relationship> graph(Relationship... rels) {
        Map<Long, Relationship> map = new LinkedHashMap<>();
        for (Relationship r : rels) {
            map.put(r.id(), r);
        }
        return map;
    }

    @Test
    void findsEveryShortestPathInEitherDirection() {
        // 1 -> 2 -> 4, 1 -> 3 -> 4, and a longer 1 -> 5 -> 6 -> 4.
        Map<Long, Relationship> g = graph(rel(10, 1, 2), rel(11, 2, 4), rel(12, 1, 3), rel(13, 4, 3),
                rel(14, 1, 5), rel(15, 5, 6), rel(16, 6, 4), rel(17, 7, 7));
        assertThat(JoinPathService.bfs(1, 4, g)).containsExactlyInAnyOrder(List.of(10L, 11L), List.of(12L, 13L));
        assertThat(JoinPathService.bfs(4, 1, g)).containsExactlyInAnyOrder(List.of(11L, 10L), List.of(13L, 12L));
        assertThat(JoinPathService.bfs(1, 7, g)).isEmpty();
        assertThat(JoinPathService.bfs(1, 2, g)).containsExactly(List.of(10L));
    }

    @Test
    void parallelKeysAreSeparatePaths() {
        Map<Long, Relationship> g = graph(rel(1, 100, 200), rel(2, 100, 200));
        assertThat(JoinPathService.bfs(100, 200, g)).containsExactlyInAnyOrder(List.of(1L), List.of(2L));
    }

    @Test
    void pathsLongerThanTheLimitAreNotFound() {
        Relationship[] chain = new Relationship[12];
        for (int i = 0; i < chain.length; i++) {
            chain[i] = rel(i + 1, i, i + 1);
        }
        Map<Long, Relationship> g = graph(chain);
        assertThat(JoinPathService.bfs(0, 3, g)).hasSize(1);
        assertThat(JoinPathService.bfs(0, 12, g)).isEmpty();
    }
}
