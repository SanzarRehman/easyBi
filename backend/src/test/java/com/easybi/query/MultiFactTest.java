package com.easybi.query;

import com.easybi.dataset.DatasetModel.Cardinality;
import com.easybi.dataset.DatasetModel.DataKind;
import com.easybi.dataset.DatasetModel.Dataset;
import com.easybi.dataset.DatasetModel.DatasetTable;
import com.easybi.dataset.DatasetModel.JoinColumn;
import com.easybi.dataset.DatasetModel.JoinType;
import com.easybi.dataset.DatasetModel.Relationship;
import com.easybi.dataset.DatasetModel.Status;
import com.easybi.query.MultiFact.FilterTables;
import com.easybi.query.MultiFact.Plan;
import com.easybi.query.MultiFact.Unit;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Branch planning. Tree: order (base) with line one-to-many and line_tax one-to-many below line, shipment
 * one-to-many (LEFT) and region many-to-one.
 */
class MultiFactTest {

    private final MultiFact fact = new MultiFact(dataset());

    private static Dataset dataset() {
        List<DatasetTable> tables = List.of(
                new DatasetTable("o", 1, "s", "order", true, null, null, null, null, null, List.of()),
                join("l", "o", JoinType.INNER, Cardinality.ONE_TO_MANY),
                join("x", "l", JoinType.LEFT, Cardinality.ONE_TO_MANY),
                join("s", "o", JoinType.LEFT, Cardinality.ONE_TO_MANY),
                join("g", "o", JoinType.LEFT, Cardinality.MANY_TO_ONE));
        return new Dataset(1, 1, "d", null, Status.PUBLISHED, 1, tables, List.of(), "a", null, "a", null, null,
                null);
    }

    private static DatasetTable join(String alias, String parent, JoinType type, Cardinality cardinality) {
        return new DatasetTable(alias, alias.hashCode(), "s", alias, true, parent, type, cardinality,
                Relationship.FOREIGN_KEY, "fk", List.of(new JoinColumn("id", parent + "_id")));
    }

    private static Unit sum(String table) {
        return new Unit("sum(" + table + ")", Set.of(table), Set.of(table), DataKind.NUMBER, false);
    }

    private static Unit max(String table) {
        return new Unit("max(" + table + ")", Set.of(table), Set.of(), DataKind.NUMBER, false);
    }

    @Test
    void aChildBelowAChildIsAFanTrapToo() {
        Plan plan = fact.plan(Set.of(), List.of(sum("l"), sum("x")), List.of());
        assertThat(plan.branches()).hasSize(2);
        assertThat(plan.branches().get(0).scope()).containsExactlyInAnyOrder("o", "l");
        assertThat(plan.branches().get(1).scope()).containsExactlyInAnyOrder("o", "l", "x");
    }

    @Test
    void valuesThatRepeatedRowsCannotChangeShareABranch() {
        Plan plan = fact.plan(Set.of(), List.of(sum("l"), max("o"), sum("s"), max("s")),
                List.of());
        assertThat(plan.branches()).hasSize(2);
        assertThat(plan.branchOf()).as("max(s) needs shipments, which would repeat the lines").containsExactly(0, 0,
                1, 1);
    }

    @Test
    void nothingToSplitWhenOnlyDimensionsOrLookupsRepeat() {
        assertThat(fact.plan(Set.of("l"), List.of(sum("o"), sum("l")), List.of())).isNull();
        assertThat(fact.plan(Set.of("g"), List.of(sum("o")), List.of())).isNull();
        assertThat(fact.plan(Set.of(), List.of(sum("o")),
                List.of(new FilterTables(Set.of("l"), true)))).as("a filter of its own").isNull();
    }

    @Test
    void filtersAreJoinedSemiJoinedOrForcedIn() {
        List<FilterTables> filters = List.of(new FilterTables(Set.of("g"), false),
                new FilterTables(Set.of("x"), true), new FilterTables(Set.of("l"), false),
                new FilterTables(Set.of("s"), false));
        Plan plan = fact.plan(Set.of(), List.of(sum("l"), sum("s")), filters);
        MultiFact.Branch lines = plan.branches().get(0);
        // The lookup is joined; line_tax would repeat lines, so it is a semi-join; the filter on shipments keeps
        // empty values on an outer join, so shipments are joined after all.
        assertThat(lines.direct()).containsExactly(0, 2, 3);
        assertThat(lines.exists()).singleElement().satisfies(e -> {
            assertThat(e.root()).isEqualTo("x");
            assertThat(e.filters()).containsExactly(1);
        });
        MultiFact.Branch shipments = plan.branches().get(1);
        // Lines are inner-joined, so any filter on them (and on line_tax below) is one semi-join.
        assertThat(shipments.direct()).containsExactly(0, 3);
        assertThat(shipments.exists()).singleElement().satisfies(e -> {
            assertThat(e.root()).isEqualTo("l");
            assertThat(e.tables()).containsExactlyInAnyOrder("l", "x");
            assertThat(e.filters()).containsExactly(1, 2);
        });
    }

    @Test
    void aFilterOverTwoFactsIsASemiJoinOnlyWhereTheOtherFactIsInnerJoined() {
        Plan plan = fact.plan(Set.of(), List.of(sum("l"), sum("s"), new Unit("count(*)",
                Set.of("o"), Set.of("o"), DataKind.NUMBER, true)), List.of(new FilterTables(Set.of("l", "s"), false)));
        MultiFact.Branch lines = plan.branches().get(0);
        assertThat(lines.scope()).contains("l", "s");
        assertThat(lines.exists()).isEmpty();
        assertThat(fact.repeat(Set.of("l"), lines.scope())).isEqualTo(new MultiFact.Repeat("l", "s"));
        MultiFact.Branch shipments = plan.branches().get(1);
        assertThat(shipments.scope()).doesNotContain("l");
        assertThat(shipments.exists()).singleElement().satisfies(e -> assertThat(e.root()).isEqualTo("l"));
        MultiFact.Branch orders = plan.branches().get(2);
        assertThat(orders.scope()).as("two tables it does not join: joined").contains("l", "s");
        assertThat(fact.repeat(Set.of("o"), orders.scope())).isNotNull();
    }
}
