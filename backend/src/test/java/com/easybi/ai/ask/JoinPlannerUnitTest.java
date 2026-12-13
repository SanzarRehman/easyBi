package com.easybi.ai.ask;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.easybi.ai.RepairLoop.Invalid;
import com.easybi.ai.ask.CatalogRetriever.Candidate;
import com.easybi.ai.ask.JoinPlanner.Plan;
import com.easybi.ai.ask.JoinPlanner.Requested;
import com.easybi.dataset.DatasetApi.TableRequest;
import com.easybi.dataset.DatasetModel.Cardinality;
import com.easybi.graph.query.GraphApi.Hop;
import com.easybi.graph.query.GraphApi.JoinPath;
import com.easybi.graph.query.GraphApi.JoinPathResult;
import com.easybi.graph.query.JoinPathService;
import com.easybi.knowledge.JoinPreferenceService;
import com.easybi.graph.relationship.RelationshipModel;
import com.easybi.graph.relationship.RelationshipModel.Method;
import com.easybi.graph.relationship.RelationshipModel.State;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** Join trees from relationship paths, and reading the table pick, without a database or model. */
class JoinPlannerUnitTest {

    private static Hop hop(long from, long to, String fromColumn, String toColumn,
                           RelationshipModel.Cardinality cardinality) {
        return new Hop(from, "s.t" + from, to, "s.t" + to, from * 100 + to, "rel." + from + "." + to,
                List.of(fromColumn), List.of(toColumn), cardinality, State.VERIFIED, Method.DATABASE_CONSTRAINT, 1.0,
                true);
    }

    private static JoinPath path(Hop... hops) {
        return new JoinPath(List.of(hops), true);
    }

    /** A path service answering from a fixed map of (from, to) to results. */
    private static JoinPathService paths(Map<String, JoinPathResult> results) {
        return paths(results, Map.of());
    }

    private static JoinPathResult found(long from, long to, JoinPath first, JoinPath... others) {
        return new JoinPathResult(from, to, true, first, others.length > 0, List.of(others), false, null);
    }

    @Test
    void bridgesAreAddedOnceAndLaterTablesReuseThem() {
        Map<String, JoinPathResult> results = new HashMap<>();
        results.put("1>3", found(1, 3, path(hop(1, 2, "id", "a_id", RelationshipModel.Cardinality.ONE_TO_MANY),
                hop(2, 3, "c_id", "id", RelationshipModel.Cardinality.MANY_TO_ONE))));
        results.put("1>2", found(1, 2, path(hop(1, 2, "id", "a_id", RelationshipModel.Cardinality.ONE_TO_MANY))));
        JoinPlanner planner = new JoinPlanner(paths(results));
        Plan plan = planner.plan(List.of(new Requested("a", 1), new Requested("c", 3), new Requested("b", 2)),
                Set.of("a", "c"), id -> "s.t" + id);
        assertThat(plan.clarification()).isNull();
        assertThat(plan.tables()).extracting(t -> t.alias() + "<" + t.parentAlias())
                .containsExactly("a<null", "b<a", "c<b");
        assertThat(plan.tables().get(1).cardinality()).isEqualTo(Cardinality.ONE_TO_MANY);
        assertThat(plan.tables().get(1).joinColumns().getFirst().childColumn()).isEqualTo("a_id");
        assertThat(plan.warnings()).isEmpty();
        // The AI path only ever joins LEFT on verified key equality: never FULL, CROSS or range conditions.
        assertThat(plan.tables().subList(1, plan.tables().size())).allSatisfy(t -> {
            assertThat(t.joinType()).isEqualTo(com.easybi.dataset.DatasetModel.JoinType.LEFT);
            assertThat(t.joinColumns()).isNotEmpty();
            assertThat(t.rangeConditions()).isNull();
        });

        // Table 1 has no relationship to itself, so naming it twice cannot be joined.
        assertThatThrownBy(() -> planner.plan(List.of(new Requested("a", 1), new Requested("x", 1)), Set.of("x"),
                id -> "t" + id)).isInstanceOf(Invalid.class).hasMessageContaining("to itself");
    }

    /** A path service with fixed paths between tables and fixed relationships from a table to itself. */
    private static JoinPathService paths(Map<String, JoinPathResult> results, Map<Long, List<JoinPath>> self) {
        return new JoinPathService(null, null, null, null) {
            @Override
            public JoinPathResult find(long from, long to, boolean includePending, boolean allowNeo4j) {
                return results.getOrDefault(from + ">" + to, new JoinPathResult(from, to, false, null, false,
                        List.of(), false, null));
            }

            @Override
            public List<JoinPath> selfPaths(long tableId) {
                return self.getOrDefault(tableId, List.of());
            }
        };
    }

    @Test
    void aTableNamedAgainJoinsToItselfAlongItsSelfRelationship() {
        // Employees (1) reference their manager, another employee; departments (2) hang off employees.
        Map<String, JoinPathResult> results = Map.of("1>2",
                found(1, 2, path(hop(1, 2, "department_id", "id", RelationshipModel.Cardinality.MANY_TO_ONE))));
        Map<Long, List<JoinPath>> self = Map.of(1L,
                List.of(path(hop(1, 1, "manager_id", "id", RelationshipModel.Cardinality.MANY_TO_ONE))));
        JoinPlanner planner = new JoinPlanner(paths(results, self));

        Plan plan = planner.plan(List.of(new Requested("e", 1), new Requested("d", 2), new Requested("manager", 1),
                new Requested("boss", 1)), Set.of("e", "manager", "boss"), id -> "s.t" + id);

        assertThat(plan.clarification()).isNull();
        // Each further copy is the row the previous copy points to: the manager, then the manager's manager.
        assertThat(plan.tables()).extracting(t -> t.alias() + "<" + t.parentAlias())
                .containsExactly("e<null", "d<e", "manager<e", "boss<manager");
        TableRequest manager = plan.tables().get(2);
        assertThat(manager.tableId()).isEqualTo(1L);
        assertThat(manager.joinType()).isEqualTo(com.easybi.dataset.DatasetModel.JoinType.LEFT);
        assertThat(manager.cardinality()).isEqualTo(Cardinality.MANY_TO_ONE);
        assertThat(manager.joinColumns().getFirst().parentColumn()).isEqualTo("manager_id");
        assertThat(manager.joinColumns().getFirst().childColumn()).isEqualTo("id");
        assertThat(plan.warnings()).anySatisfy(w -> assertThat(w).contains("to itself"));
    }

    @Test
    void severalSelfRelationshipsAskWhichOneUnlessOneWasChosen() {
        JoinPath manager = path(hop(1, 1, "manager_id", "id", RelationshipModel.Cardinality.MANY_TO_ONE));
        JoinPath mentor = path(new Hop(1, "s.t1", 1, "s.t1", 777, "rel.mentor", List.of("mentor_id"), List.of("id"),
                RelationshipModel.Cardinality.MANY_TO_ONE, State.VERIFIED, Method.DATABASE_CONSTRAINT, 1.0, true));
        JoinPlanner planner = new JoinPlanner(paths(Map.of(), Map.of(1L, List.of(manager, mentor))));
        List<Requested> requested = List.of(new Requested("e", 1), new Requested("m", 1));

        Plan asked = planner.plan(requested, Set.of("m"), id -> "s.t" + id);
        assertThat(asked.tables()).isEmpty();
        assertThat(asked.clarification().question()).contains("to itself");
        assertThat(asked.clarification().options()).hasSize(2);

        Plan chosen = planner.plan(requested, Set.of("m"), id -> "s.t" + id,
                List.of(asked.clarification().paths().get(1)));
        assertThat(chosen.clarification()).isNull();
        assertThat(chosen.tables().get(1).joinColumns().getFirst().parentColumn()).isEqualTo("mentor_id");
    }

    @Test
    void anUnusedCopyWithoutASelfRelationshipIsLeftOutWithAWarning() {
        JoinPlanner planner = new JoinPlanner(paths(Map.of(), Map.of()));
        Plan plan = planner.plan(List.of(new Requested("a", 1), new Requested("x", 1)), Set.of("a"), id -> "s.t" + id);
        assertThat(plan.tables()).extracting(TableRequest::alias).containsExactly("a");
        assertThat(plan.warnings()).anySatisfy(w -> assertThat(w).contains("left out"));
    }

    @Test
    void ambiguityIsResolvedByKnownTablesOrBecomesAQuestion() {
        JoinPath viaB = path(hop(1, 2, "id", "a_id", RelationshipModel.Cardinality.ONE_TO_MANY),
                hop(2, 4, "d_id", "id", RelationshipModel.Cardinality.MANY_TO_ONE));
        JoinPath viaC = path(hop(1, 3, "id", "a_id", RelationshipModel.Cardinality.ONE_TO_MANY),
                hop(3, 4, "d_id", "id", RelationshipModel.Cardinality.MANY_TO_ONE));
        JoinPathResult both = found(1, 4, viaB, viaC);
        assertThat(JoinPlanner.choose(both, Set.of(1L, 3L, 4L), Set.of(1L))).isSameAs(viaC);
        assertThat(JoinPlanner.choose(both, Set.of(1L, 4L), Set.of(1L))).isNull();

        JoinPlanner planner = new JoinPlanner(paths(Map.of("1>4", both)));
        Plan plan = planner.plan(List.of(new Requested("a", 1), new Requested("d", 4)), Set.of("d"),
                id -> "s.t" + id);
        assertThat(plan.tables()).isEmpty();
        assertThat(plan.clarification().options()).containsExactly(
                "s.t1.id → s.t2.a_id, then s.t2.d_id → s.t4.id", "s.t1.id → s.t3.a_id, then s.t3.d_id → s.t4.id");
    }

    @Test
    void thePathStewardsPreferIsUsedInsteadOfAskingButNeverAddsAPath() {
        JoinPath viaB = path(hop(1, 2, "id", "a_id", RelationshipModel.Cardinality.ONE_TO_MANY),
                hop(2, 4, "d_id", "id", RelationshipModel.Cardinality.MANY_TO_ONE));
        JoinPath viaC = path(hop(1, 3, "id", "a_id", RelationshipModel.Cardinality.ONE_TO_MANY),
                hop(3, 4, "d_id", "id", RelationshipModel.Cardinality.MANY_TO_ONE));
        java.util.concurrent.atomic.AtomicReference<List<Long>> preferred = new java.util.concurrent.atomic
                .AtomicReference<>(List.of(103L, 304L));
        JoinPreferenceService preferences = new JoinPreferenceService(null, null, null, null, null) {
            @Override
            public Map<List<Long>, List<Long>> preferredBetween(Set<Long> tables) {
                return preferred.get() == null ? Map.of() : Map.of(List.of(1L, 4L), preferred.get());
            }
        };
        JoinPlanner planner = new JoinPlanner(paths(Map.of("1>4", found(1, 4, viaB, viaC))), preferences);
        List<Requested> requested = List.of(new Requested("a", 1), new Requested("d", 4));

        Plan plan = planner.plan(requested, Set.of("d"), id -> "s.t" + id);
        assertThat(plan.clarification()).isNull();
        assertThat(plan.tables()).extracting(t -> t.alias() + "<" + t.parentAlias() + ":" + t.tableId())
                .containsExactly("a<null:1", "t3<a:3", "d<t3:4");
        assertThat(plan.warnings()).anyMatch(w -> w.contains("data stewards prefer: s.t1.id → s.t3.a_id"));

        // The user's own choice wins over the preference.
        Plan chosen = planner.plan(requested, Set.of("d"), id -> "s.t" + id, List.of(JoinChoice.of(viaB)));
        assertThat(chosen.tables()).extracting(t -> t.tableId()).containsExactly(1L, 2L, 4L);

        // A preference that is not one of the paths found now asks again.
        preferred.set(List.of(102L, 999L));
        assertThat(planner.plan(requested, Set.of("d"), id -> "s.t" + id).clarification()).isNotNull();
        preferred.set(null);
        assertThat(planner.plan(requested, Set.of("d"), id -> "s.t" + id).clarification()).isNotNull();
        assertThat(preferences.preferredAmong(found(1, 4, viaB))).as("not ambiguous").isNull();
        assertThat(preferences.preferredAmong(null)).isNull();
    }

    @Test
    void aChosenPathIsUsedOnlyWhenItIsOneOfTheVerifiedPathsFound() {
        JoinPath viaB = path(hop(1, 2, "id", "a_id", RelationshipModel.Cardinality.ONE_TO_MANY),
                hop(2, 4, "d_id", "id", RelationshipModel.Cardinality.MANY_TO_ONE));
        JoinPath viaC = path(hop(1, 3, "id", "a_id", RelationshipModel.Cardinality.ONE_TO_MANY),
                hop(3, 4, "d_id", "id", RelationshipModel.Cardinality.MANY_TO_ONE));
        JoinPlanner planner = new JoinPlanner(paths(Map.of("1>4", found(1, 4, viaB, viaC))));
        List<Requested> requested = List.of(new Requested("a", 1), new Requested("d", 4));

        Plan asked = planner.plan(requested, Set.of("d"), id -> "s.t" + id);
        assertThat(asked.clarification().paths()).hasSize(2);
        assertThat(asked.clarification().paths().get(1).relationshipIds()).containsExactly(103L, 304L);
        assertThat(asked.clarification().paths().get(1).description())
                .isEqualTo(asked.clarification().options().get(1));
        assertThat(asked.clarification().id()).isNull();

        Plan answered = planner.plan(requested, Set.of("d"), id -> "s.t" + id,
                List.of(asked.clarification().paths().get(0), asked.clarification().paths().get(1)));
        assertThat(answered.clarification()).isNull();
        assertThat(answered.tables()).extracting(t -> t.alias() + "<" + t.parentAlias() + ":" + t.tableId())
                .as("the latest choice wins").containsExactly("a<null:1", "t3<a:3", "d<t3:4");

        // A choice that is not among the paths found now (or no ambiguity) changes nothing.
        JoinChoice stale = new JoinChoice(List.of(102L, 999L), "gone");
        assertThat(planner.plan(requested, Set.of("d"), id -> "s.t" + id, List.of(stale)).clarification())
                .isNotNull();
        assertThat(JoinPlanner.chosen(found(1, 4, viaB), List.of(JoinChoice.of(viaC)))).isNull();
        assertThat(JoinPlanner.chosen(found(1, 4, viaB, viaC), null)).isNull();
    }

    @Test
    void aChoiceMatchesItsRelationshipsInAnyOrderOrDirection() {
        JoinPath forward = path(hop(1, 2, "id", "a_id", RelationshipModel.Cardinality.ONE_TO_MANY),
                hop(2, 4, "d_id", "id", RelationshipModel.Cardinality.MANY_TO_ONE));
        JoinChoice choice = new JoinChoice(List.of(204L, 102L), "x");
        assertThat(choice.relationshipIds()).containsExactly(102L, 204L);
        assertThat(choice.matches(forward)).isTrue();
        assertThat(choice.matches(path(hop(1, 2, "id", "a_id", RelationshipModel.Cardinality.ONE_TO_MANY))))
                .isFalse();
        assertThat(new JoinChoice(null, "none").matches(forward)).isFalse();
        assertThat(JoinChoice.of(forward)).isEqualTo(new JoinChoice(List.of(102L, 204L),
                "s.t1.id → s.t2.a_id, then s.t2.d_id → s.t4.id"));
    }

    @Test
    void manyToManyAndAliasesAndMissingPaths() {
        assertThatThrownBy(() -> JoinPlanner.cardinality(hop(1, 2, "x", "y",
                RelationshipModel.Cardinality.MANY_TO_MANY))).isInstanceOf(Invalid.class)
                .hasMessageContaining("many-to-many");
        assertThat(JoinPlanner.cardinality(hop(1, 2, "x", "y", RelationshipModel.Cardinality.ONE_TO_ONE)))
                .isEqualTo(Cardinality.ONE_TO_ONE);
        assertThat(JoinPlanner.bridgeAlias("sales.Order Line", Set.of("order_line"), List.of()))
                .isEqualTo("order_line_2");
        assertThat(JoinPlanner.bridgeAlias("2024", Set.of(), List.of())).isEqualTo("t_2024");
        assertThat(JoinPlanner.bridgeAlias("x".repeat(60), Set.of(), List.of("a"))).hasSize(40);

        JoinPlanner none = new JoinPlanner(paths(Map.of()));
        assertThat(none.plan(List.of(new Requested("a", 1), new Requested("b", 2)), Set.of("a"), id -> "s.t" + id)
                .warnings()).containsExactly("s.t2 was left out: no verified relationship links it to s.t1");
        assertThatThrownBy(() -> none.plan(List.of(new Requested("a", 1), new Requested("b", 2)), Set.of("b"),
                id -> "s.t" + id)).isInstanceOf(Invalid.class).hasMessageContaining("No verified relationship");
    }

    @Test
    void theTablePickKeepsOnlyListedTablesInOrder() {
        JsonMapper json = JsonMapper.builder().build();
        Candidate a = new Candidate(1, "s", "a", "TABLE", "  A   table\nabout things ", null, null, null, 1);
        Candidate b = new Candidate(2, "s", "b", "TABLE", "comment", "x".repeat(200), "SUGGESTED", null, 1);
        Candidate c = new Candidate(3, "s", "c", "TABLE", null, "rejected text", "REJECTED", null, 1);
        List<Candidate> pool = List.of(a, b, c);
        assertThat(TableSelection.chosen(json.readTree("{\"tableIds\": [3, 9, \"x\", 1, 3, 2]}"), pool, 2))
                .containsExactly(c, a);
        assertThat(TableSelection.chosen(json.readTree("{\"tables\": [1]}"), pool, 2)).isEmpty();
        assertThat(TableSelection.chosen(null, pool, 2)).isEmpty();
        List<Map<String, Object>> compact = TableSelection.compact(pool);
        assertThat(compact.get(0)).containsEntry("description", "A table about things").containsEntry("name", "s.a");
        assertThat((String) compact.get(1).get("description")).hasSize(TableSelection.MAX_DESCRIPTION).endsWith("…");
        assertThat(compact.get(2)).doesNotContainKey("description");
        assertThat(AskPrompts.selectionSystem(5)).contains("at most 5");
    }
}
