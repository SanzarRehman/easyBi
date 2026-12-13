package com.easybi.knowledge;

import com.easybi.common.ApiException;
import com.easybi.graph.query.GraphApi.Hop;
import com.easybi.graph.query.GraphApi.JoinPath;
import com.easybi.graph.relationship.RelationshipModel.Cardinality;
import com.easybi.graph.relationship.RelationshipModel.Endpoint;
import com.easybi.graph.relationship.RelationshipModel.Method;
import com.easybi.graph.relationship.RelationshipModel.Relationship;
import com.easybi.graph.relationship.RelationshipModel.State;
import java.util.List;
import java.util.Map;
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

    private static Hop hop(long from, long to, long relationshipId) {
        return new Hop(from, "t" + from, to, "t" + to, relationshipId, "rel." + relationshipId, List.of("x"),
                List.of("id"), Cardinality.MANY_TO_ONE, State.VERIFIED, Method.HUMAN_DEFINED, 1, true);
    }

    private static JoinPath path(Hop... hops) {
        return new JoinPath(List.of(hops), true);
    }

    @Test
    void aPreferenceForTheWholePathPicksIt() {
        JoinPath assigned = path(hop(1, 2, 10));
        JoinPath previous = path(hop(1, 2, 11));
        assertThat(JoinPreferenceService.pick(List.of(assigned, previous), Map.of(List.of(1L, 2L), List.of(10L))))
                .isSameAs(assigned);
        assertThat(JoinPreferenceService.pick(List.of(assigned, previous), Map.of(List.of(1L, 2L), List.of(12L))))
                .as("a preferred path no longer offered picks nothing").isNull();
        assertThat(JoinPreferenceService.pick(List.of(assigned, previous), Map.of())).isNull();
    }

    @Test
    void aPreferenceForPartOfThePathDropsTheCandidatesThatTakeAnotherWayThere() {
        // assignments(1) -> employees(2) -> departments(3): the steward preferred 1 -> 2 along relationship 10.
        JoinPath assigned = path(hop(1, 2, 10), hop(2, 3, 20));
        JoinPath previous = path(hop(1, 2, 11), hop(2, 3, 20));
        Map<List<Long>, List<Long>> preferred = Map.of(List.of(1L, 2L), List.of(10L));
        assertThat(JoinPreferenceService.pick(List.of(previous, assigned), preferred)).isSameAs(assigned);
        // Read from the other end (departments first), the segment is still found.
        JoinPath reversedAssigned = path(hop(3, 2, 20), hop(2, 1, 10));
        JoinPath reversedPrevious = path(hop(3, 2, 20), hop(2, 1, 11));
        assertThat(JoinPreferenceService.pick(List.of(reversedPrevious, reversedAssigned), preferred))
                .isSameAs(reversedAssigned);
    }

    @Test
    void candidatesThePreferenceSaysNothingAboutKeepItAmbiguous() {
        // A third path reaches departments without passing assignments -> employees: the preference cannot rule on
        // it, so two candidates remain and Ask still asks.
        JoinPath assigned = path(hop(1, 2, 10), hop(2, 3, 20));
        JoinPath previous = path(hop(1, 2, 11), hop(2, 3, 20));
        JoinPath analyst = path(hop(1, 4, 30), hop(4, 3, 31));
        Map<List<Long>, List<Long>> preferred = Map.of(List.of(1L, 2L), List.of(10L));
        assertThat(JoinPreferenceService.pick(List.of(assigned, previous, analyst), preferred)).isNull();
        assertThat(JoinPreferenceService.pick(List.of(assigned, previous, analyst),
                Map.of(List.of(1L, 2L), List.of(10L), List.of(1L, 3L), List.of(10L, 20L))))
                .as("a preference for the whole path decides").isSameAs(assigned);
    }

    @Test
    void theTablesOfAPathRunFromItsStartToItsEnd() {
        assertThat(JoinPreferenceService.tables(path(hop(3, 2, 20), hop(2, 1, 10)))).containsExactly(3L, 2L, 1L);
    }
}
