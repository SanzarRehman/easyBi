package com.easybi.knowledge;

import com.easybi.common.ApiException;
import com.easybi.graph.relationship.RelationshipModel.Cardinality;
import com.easybi.graph.relationship.RelationshipModel.Endpoint;
import com.easybi.graph.relationship.RelationshipModel.Method;
import com.easybi.graph.relationship.RelationshipModel.Relationship;
import com.easybi.graph.relationship.RelationshipModel.State;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JoinPreferenceUnitTest {

    private static Relationship rel(long id, long from, String fromColumn, long to, String toColumn) {
        return new Relationship(id, "rel." + id, "c", new Endpoint(from, "c.t" + from, "s", "t" + from,
                List.of(fromColumn), true), new Endpoint(to, "c.t" + to, "s", "t" + to, List.of(toColumn), true),
                Cardinality.MANY_TO_ONE, Method.HUMAN_DEFINED, 1, State.VERIFIED, null, null, null, null, null, null,
                null, null);
    }

    @Test
    void aPathHasTwoEndsAndIsDescribedFromEitherEnd() {
        List<Relationship> path = List.of(rel(7, 2, "c_id", 3, "id"), rel(5, 2, "a_id", 1, "id"));
        long[] ends = JoinPreferenceService.ends(path);
        assertThat(ends).containsExactlyInAnyOrder(1L, 3L);
        assertThat(JoinPreferenceService.describe(path, 1))
                .isEqualTo("s.t1.id → s.t2.a_id, then s.t2.c_id → s.t3.id");
        assertThat(JoinPreferenceService.describe(path, 3))
                .isEqualTo("s.t3.id → s.t2.c_id, then s.t2.a_id → s.t1.id");
        assertThat(JoinPreferenceService.ends(List.of(rel(1, 1, "x", 2, "y")))).containsExactlyInAnyOrder(1L, 2L);
    }

    @Test
    void relationshipsThatAreNotOnePathAreRefused() {
        assertThatThrownBy(() -> JoinPreferenceService.ends(List.of(rel(1, 1, "x", 1, "y"))))
                .isInstanceOf(ApiException.class).hasMessageContaining("itself");
        assertThatThrownBy(() -> JoinPreferenceService.ends(List.of(rel(1, 1, "x", 2, "y"), rel(2, 3, "x", 4, "y"))))
                .isInstanceOf(ApiException.class).hasMessageContaining("one path");
        assertThatThrownBy(() -> JoinPreferenceService.ends(List.of(rel(1, 1, "x", 2, "y"), rel(2, 1, "z", 2, "w"))))
                .as("a cycle has no ends").isInstanceOf(ApiException.class);
    }
}
