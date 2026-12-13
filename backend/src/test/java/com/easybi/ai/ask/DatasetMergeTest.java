package com.easybi.ai.ask;

import com.easybi.dataset.DatasetApi.FieldRequest;
import com.easybi.dataset.DatasetApi.TableRequest;
import com.easybi.dataset.DatasetModel.Aggregation;
import com.easybi.dataset.DatasetModel.CalculatedField;
import com.easybi.dataset.DatasetModel.Cardinality;
import com.easybi.dataset.DatasetModel.Dataset;
import com.easybi.dataset.DatasetModel.DatasetField;
import com.easybi.dataset.DatasetModel.DatasetTable;
import com.easybi.dataset.DatasetModel.FieldFormat;
import com.easybi.dataset.DatasetModel.FieldRole;
import com.easybi.dataset.DatasetModel.JoinColumn;
import com.easybi.dataset.DatasetModel.JoinType;
import com.easybi.dataset.DatasetModel.Relationship;
import com.easybi.dataset.DatasetModel.Status;
import com.easybi.dataset.DatasetResolver.Resolved;
import com.easybi.query.QueryDefinition;
import com.easybi.query.QueryDefinition.Dimension;
import com.easybi.query.QueryDefinition.Direction;
import com.easybi.query.QueryDefinition.Filter;
import com.easybi.query.QueryDefinition.HavingFilter;
import com.easybi.query.QueryDefinition.Measure;
import com.easybi.query.QueryDefinition.Modifier;
import com.easybi.query.QueryDefinition.ModifierType;
import com.easybi.query.QueryDefinition.Operator;
import com.easybi.query.QueryDefinition.Sort;
import com.easybi.query.QueryDefinition.TimeGrain;
import com.easybi.query.QueryDefinition.TopN;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class DatasetMergeTest {

    private static final long ORDERS = 1;
    private static final long CUSTOMER = 2;
    private static final long PAYMENTS = 3;

    private static DatasetTable base(String alias, long id) {
        return new DatasetTable(alias, id, "s", "t" + id, true, null, null, null, null, null, List.of());
    }

    private static DatasetTable join(String alias, long id, String parent, JoinType type, String parentColumn,
                                     String childColumn) {
        return new DatasetTable(alias, id, "s", "t" + id, true, parent, type, Cardinality.MANY_TO_ONE,
                Relationship.FOREIGN_KEY, null, List.of(new JoinColumn(parentColumn, childColumn)));
    }

    private static DatasetField dim(String name, String alias, String column) {
        return new DatasetField(name, alias, column, name, null, FieldRole.DIMENSION, Aggregation.NONE,
                FieldFormat.TEXT, "text");
    }

    private static DatasetField sum(String name, String alias, String column) {
        return new DatasetField(name, alias, column, name, null, FieldRole.MEASURE, Aggregation.SUM,
                FieldFormat.CURRENCY, "numeric");
    }

    private static Dataset dataset(List<DatasetTable> tables, List<DatasetField> fields,
                                   List<CalculatedField> calculated) {
        return new Dataset(9, 5, "Board data", "shared", Status.DRAFT, 1, tables, fields, "a", null, "a", null,
                null, null, calculated);
    }

    private static Dataset orders() {
        return dataset(List.of(base("o", ORDERS)),
                List.of(dim("status", "o", "status"), sum("total_amount", "o", "total_amount")), List.of());
    }

    private static List<String> tables(DatasetMerge.Merged m) {
        return m.request().tables().stream().map(t -> t.alias() + ">" + t.tableId() + "<" + t.parentAlias())
                .toList();
    }

    private static List<String> fields(DatasetMerge.Merged m) {
        return m.request().fields().stream().map(f -> f.name() + "=" + f.tableAlias() + "." + f.column()).toList();
    }

    @Test
    void aNewJoinedTableAndItsFieldsAreAddedBelowTheSameBase() {
        Resolved proposal = new Resolved(List.of(base("so", ORDERS),
                join("c", CUSTOMER, "so", JoinType.LEFT, "customer_id", "id")),
                List.of(dim("region", "c", "region"), sum("total_amount", "so", "total_amount")), List.of());

        DatasetMerge.Merged merged = DatasetMerge.merge(orders(), proposal, Set.of()).orElseThrow();

        assertThat(merged.adds()).isTrue();
        assertThat(merged.addedTables()).isEqualTo(1);
        assertThat(merged.addedFields()).isEqualTo(1);
        assertThat(tables(merged)).containsExactly("o>1<null", "c>2<o");
        assertThat(fields(merged)).containsExactly("status=o.status", "total_amount=o.total_amount",
                "region=c.region");
        assertThat(merged.renames()).isEmpty();
        assertThat(merged.request().name()).isEqualTo("Board data");
        assertThat(merged.request().workspaceId()).isEqualTo(5);
        TableRequest added = merged.request().tables().get(1);
        assertThat(added.joinType()).isEqualTo(JoinType.LEFT);
        assertThat(added.joinColumns()).containsExactly(new JoinColumn("customer_id", "id"));
    }

    @Test
    void aProposalTheDatasetAlreadyCoversAddsNothingAndUsesItsNames() {
        Dataset target = dataset(List.of(base("o", ORDERS),
                        join("c", CUSTOMER, "o", JoinType.LEFT, "customer_id", "id")),
                List.of(dim("status", "o", "status"), dim("customer_region", "c", "region"),
                        sum("total_amount", "o", "total_amount")), List.of());
        Resolved proposal = new Resolved(List.of(base("x", ORDERS),
                join("cu", CUSTOMER, "x", JoinType.LEFT, "customer_id", "id")),
                List.of(dim("region", "cu", "region")), List.of());

        DatasetMerge.Merged merged = DatasetMerge.merge(target, proposal, Set.of()).orElseThrow();

        assertThat(merged.adds()).isFalse();
        assertThat(merged.renames()).containsExactly(Map.entry("region", "customer_region"));
        assertThat(tables(merged)).containsExactly("o>1<null", "c>2<o");
    }

    @Test
    void aTakenNameIsRenamedAndASameNamedMatchWins() {
        Dataset target = dataset(List.of(base("c", ORDERS)), List.of(dim("status", "c", "status"),
                dim("state", "c", "status"), sum("total_amount", "c", "total_amount")), List.of());
        Resolved proposal = new Resolved(List.of(base("o", ORDERS),
                join("c", CUSTOMER, "o", JoinType.LEFT, "customer_id", "id")),
                List.of(dim("state", "o", "status"), dim("status", "c", "region")), List.of());

        DatasetMerge.Merged merged = DatasetMerge.merge(target, proposal, Set.of("status_2")).orElseThrow();

        // The joined table's alias "c" is taken by the base: it becomes c_2. "state" matches by name and column.
        assertThat(tables(merged)).containsExactly("c>1<null", "c_2>2<c");
        assertThat(fields(merged)).endsWith("status_3=c_2.region");
        assertThat(merged.renames()).containsExactly(Map.entry("status", "status_3"));
    }

    @Test
    void aFieldUsedDifferentlyIsAddedAgainRatherThanChangingTheChart() {
        DatasetField count = new DatasetField("total_amount", "o", "total_amount", "n", null, FieldRole.MEASURE,
                Aggregation.AVG, FieldFormat.NUMBER, "numeric");
        Resolved proposal = new Resolved(List.of(base("o", ORDERS)), List.of(count), List.of());

        DatasetMerge.Merged merged = DatasetMerge.merge(orders(), proposal, Set.of()).orElseThrow();

        assertThat(fields(merged)).endsWith("total_amount_2=o.total_amount");
        assertThat(merged.renames()).containsExactly(Map.entry("total_amount", "total_amount_2"));
    }

    @Test
    void anotherBaseAnInnerOrUnknownJoinIsNotMerged() {
        Resolved otherBase = new Resolved(List.of(base("c", CUSTOMER)), List.of(dim("region", "c", "region")),
                List.of());
        Resolved inner = new Resolved(List.of(base("o", ORDERS),
                join("c", CUSTOMER, "o", JoinType.INNER, "customer_id", "id")), List.of(), List.of());
        Resolved orphan = new Resolved(List.of(base("o", ORDERS),
                join("p", PAYMENTS, "missing", JoinType.LEFT, "id", "order_id")), List.of(), List.of());
        Resolved empty = new Resolved(List.of(), List.of(), List.of());

        assertThat(DatasetMerge.merge(orders(), otherBase, Set.of())).isEmpty();
        assertThat(DatasetMerge.merge(orders(), inner, Set.of())).isEmpty();
        assertThat(DatasetMerge.merge(orders(), orphan, Set.of())).isEmpty();
        assertThat(DatasetMerge.merge(orders(), empty, Set.of())).isEmpty();
    }

    @Test
    void aJoinOnOtherColumnsIsAnotherTable() {
        Dataset target = dataset(List.of(base("o", ORDERS),
                        join("c", CUSTOMER, "o", JoinType.LEFT, "customer_id", "id")),
                List.of(dim("status", "o", "status")), List.of());
        Resolved proposal = new Resolved(List.of(base("o", ORDERS),
                join("c", CUSTOMER, "o", JoinType.LEFT, "billing_customer_id", "id")),
                List.of(dim("billing_region", "c", "region")), List.of());

        DatasetMerge.Merged merged = DatasetMerge.merge(target, proposal, Set.of()).orElseThrow();

        assertThat(tables(merged)).containsExactly("o>1<null", "c>2<o", "c_2>2<o");
        assertThat(fields(merged)).endsWith("billing_region=c_2.region");
    }

    @Test
    void calculatedFieldsAreKeptWhenTheSameAndRenamedWithTheirReferencesOtherwise() {
        CalculatedField share = new CalculatedField("share", null, null, "[total_amount] / 100", FieldRole.MEASURE,
                Aggregation.SUM, null);
        Dataset target = dataset(List.of(base("o", ORDERS)),
                List.of(dim("status", "o", "status"), sum("total_amount", "o", "total_amount")), List.of(share));
        CalculatedField sameShare = new CalculatedField("share", null, null, "[total_amount]  /  100",
                FieldRole.MEASURE, Aggregation.SUM, null);
        CalculatedField otherShare = new CalculatedField("share", null, null, "[amount] / 10", FieldRole.MEASURE,
                Aggregation.SUM, null);
        Resolved same = new Resolved(List.of(base("o", ORDERS)), List.of(sum("total_amount", "o",
                "total_amount")), List.of(), List.of(sameShare));
        Resolved other = new Resolved(List.of(base("o", ORDERS)), List.of(dim("amount", "o", "status")),
                List.of(), List.of(otherShare));

        DatasetMerge.Merged kept = DatasetMerge.merge(target, same, Set.of()).orElseThrow();
        assertThat(kept.adds()).isFalse();
        assertThat(kept.request().calculatedFields()).hasSize(1);

        DatasetMerge.Merged renamed = DatasetMerge.merge(target, other, Set.of()).orElseThrow();
        // "amount" on the status column is the dataset's "status"; the other formula gets a free name.
        assertThat(renamed.renames()).containsEntry("amount", "status").containsEntry("share", "share_2");
        assertThat(renamed.request().calculatedFields()).extracting(c -> c.name() + ":" + c.expression())
                .containsExactly("share:[total_amount] / 100", "share_2:[status] / 10");
    }

    @Test
    void theQueryFollowsTheRenamesEverywhereButItsOwnCalculatedFields() {
        QueryDefinition q = new QueryDefinition(1L,
                List.of(new Dimension("region", null), new Dimension("day", TimeGrain.MONTH)),
                List.of(new Measure("amount", Aggregation.SUM, new Modifier(ModifierType.RUNNING_TOTAL,
                        "day__month", List.of("region"), null, null)), new Measure(null, Aggregation.COUNT)),
                List.of(new Filter("region", Operator.IN, List.of("N"))),
                List.of(new Sort("amount__sum", Direction.DESC), new Sort("region", Direction.ASC)), 100,
                List.of(new QueryDefinition.CalculatedField("double", "[amount] * 2", null, null),
                        new QueryDefinition.CalculatedField("region_label", "[region]", null, null)),
                List.of(new HavingFilter("amount__sum", null, Operator.GT, List.of(1))),
                new TopN("amount", null, 5, null, List.of("region"), false));
        Map<String, String> renames = Map.of("region", "region_2", "amount", "total", "day", "order_day",
                "region_label", "should_not_apply");

        QueryDefinition r = DatasetMerge.rename(q, renames);

        assertThat(r.dimensions()).extracting(Dimension::field).containsExactly("region_2", "order_day");
        assertThat(r.measures().getFirst().field()).isEqualTo("total");
        assertThat(r.measures().getFirst().modifier().along()).isEqualTo("order_day__month");
        assertThat(r.measures().getFirst().modifier().partitionBy()).containsExactly("region_2");
        assertThat(r.measures().get(1).field()).isNull();
        assertThat(r.filters().getFirst().field()).isEqualTo("region_2");
        assertThat(r.sort()).extracting(Sort::field).containsExactly("total__sum", "region_2");
        assertThat(r.having().getFirst().field()).isEqualTo("total__sum");
        assertThat(r.topN().field()).isEqualTo("total");
        assertThat(r.topN().partitionBy()).containsExactly("region_2");
        assertThat(r.calculatedFields()).extracting(c -> c.name() + ":" + c.expression())
                .containsExactly("double:[total] * 2", "region_label:[region_2]");
        assertThat(r.limit()).isEqualTo(100);
        assertThat(DatasetMerge.rename(q, Map.of())).isSameAs(q);
    }

    @Test
    void resultColumnsFollowTheLongestRenamedField() {
        Map<String, String> renames = Map.of("a", "x", "a__b", "y");
        assertThat(DatasetMerge.column("a__b__sum", renames)).isEqualTo("y__sum");
        assertThat(DatasetMerge.column("a__sum", renames)).isEqualTo("x__sum");
        assertThat(DatasetMerge.column("ab__sum", renames)).isEqualTo("ab__sum");
        assertThat(DatasetMerge.column(null, renames)).isNull();
    }

    @Test
    void freeNamesStayWithinTheLimit() {
        assertThat(DatasetMerge.free("abc", Set.of(), 5)).isEqualTo("abc");
        assertThat(DatasetMerge.free("abcdefg", Set.of(), 5)).isEqualTo("abcde");
        assertThat(DatasetMerge.free("abcde", Set.of("abcde"), 5)).isEqualTo("abc_2");
        assertThat(DatasetMerge.free("ab", Set.of("ab", "ab_2"), 5)).isEqualTo("ab_3");
        assertThat(DatasetMerge.rewrite(null, Map.of("a", "b"))).isNull();
        assertThat(DatasetMerge.rewrite("[a] + [ab]", Map.of("a", "b"))).isEqualTo("[b] + [ab]");
    }

    @Test
    void fieldRequestsKeepLabelsAndFormats() {
        Resolved proposal = new Resolved(List.of(base("o", ORDERS)), List.of(new DatasetField("revenue", "o",
                "total_amount", "Revenue", "What was sold", FieldRole.MEASURE, Aggregation.SUM, FieldFormat.NUMBER,
                "numeric")), List.of());
        FieldRequest added = DatasetMerge.merge(orders(), proposal, Set.of()).orElseThrow().request().fields()
                .getLast();
        assertThat(added).isEqualTo(new FieldRequest("revenue", "o", "total_amount", "Revenue", "What was sold",
                FieldRole.MEASURE, Aggregation.SUM, FieldFormat.NUMBER));
    }
}
