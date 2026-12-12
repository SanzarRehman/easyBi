package com.easybi.ai.learn;

import com.easybi.ai.learn.ExampleFootprint.ColumnRef;
import com.easybi.dataset.DatasetModel.Aggregation;
import com.easybi.dataset.DatasetModel.CalculatedField;
import com.easybi.dataset.DatasetModel.Dataset;
import com.easybi.dataset.DatasetModel.DatasetField;
import com.easybi.dataset.DatasetModel.DatasetTable;
import com.easybi.dataset.DatasetModel.FieldRole;
import com.easybi.dataset.DatasetModel.JoinColumn;
import com.easybi.dataset.DatasetModel.Status;
import com.easybi.query.QueryDefinition;
import com.easybi.query.QueryDefinition.Dimension;
import com.easybi.query.QueryDefinition.Filter;
import com.easybi.query.QueryDefinition.Measure;
import com.easybi.query.QueryDefinition.Operator;
import java.time.OffsetDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class LearnUnitTest {

    private static DatasetField field(String name, String alias, String column) {
        return new DatasetField(name, alias, column, name, null, FieldRole.DIMENSION, Aggregation.NONE, null, "text");
    }

    private static Dataset orders() {
        OffsetDateTime now = OffsetDateTime.now();
        return new Dataset(1, 1, "Orders", null, Status.PUBLISHED, 1, List.of(
                new DatasetTable("o", 10, "sales", "orders", true, null, null, null, null, null, List.of()),
                new DatasetTable("c", 11, "sales", "customer", true, "o", null, null, null, null,
                        List.of(new JoinColumn("customer_id", "id"))),
                new DatasetTable("old", 12, "sales", "gone", false, "o", null, null, null, null, List.of())),
                List.of(field("status", "o", "status"), field("amount", "o", "total"),
                        field("region", "c", "region"), field("secret", "c", "ssn")),
                "a", now, "a", now, null, null,
                List.of(new CalculatedField("net", null, null, "[amount] * 0.9", FieldRole.MEASURE, Aggregation.NONE,
                                null),
                        new CalculatedField("north", null, null, "IF([Region] = 'North', 1, 0)", FieldRole.MEASURE,
                                Aggregation.NONE, null)));
    }

    @Test
    void footprintFollowsFieldsFormulasAndValues() {
        QueryDefinition plain = new QueryDefinition(1L, List.of(new Dimension("Status", null)),
                List.of(new Measure("net", Aggregation.NONE, null)), List.of(), List.of(), null);
        ExampleFootprint f = ExampleFootprint.of(orders(), plain);
        assertThat(f.tableIds()).containsExactly(10L, 11L);
        assertThat(f.columns()).containsExactly(new ColumnRef(10, "status"), new ColumnRef(10, "total"));
        assertThat(f.filterValues()).isFalse();

        QueryDefinition filtered = new QueryDefinition(1L, List.of(), List.of(new Measure("north", null, null)),
                List.of(new Filter("status", Operator.IS_NULL, null)), List.of(), null);
        ExampleFootprint g = ExampleFootprint.of(orders(), filtered);
        assertThat(g.columns()).containsExactly(new ColumnRef(10, "status"), new ColumnRef(11, "region"));
        assertThat(g.filterValues()).isTrue(); // the text literal in the formula

        QueryDefinition values = new QueryDefinition(1L, List.of(), List.of(new Measure("amount", Aggregation.SUM, null)),
                List.of(new Filter("status", Operator.EQ, List.of("OPEN"))), List.of(), null,
                List.of(new QueryDefinition.CalculatedField("double", "[amount] * 2", null, null)), null, null);
        assertThat(ExampleFootprint.of(orders(), values).filterValues()).isTrue();

        ExampleFootprint whole = ExampleFootprint.whole(orders(), plain);
        assertThat(whole.columns()).contains(new ColumnRef(11, "ssn"), new ColumnRef(11, "id"),
                new ColumnRef(10, "customer_id"));
    }

    @Test
    void overlapAndCosine() {
        assertThat(AskExamples.overlap(List.of("revenue", "statu", "2024"), List.of("revenue", "statu", "2023")))
                .isEqualTo(2.0 / 3);
        assertThat(AskExamples.overlap(List.of("order"), List.of("orders", "count"))).isEqualTo(0.5);
        assertThat(AskExamples.overlap(List.of(), List.of("a"))).isZero();
        assertThat(AskExamples.cosine(new float[] {1, 0}, new float[] {1, 0})).isEqualTo(1.0);
        assertThat(AskExamples.cosine(new float[] {1, 0}, new float[] {0, 1})).isZero();
        assertThat(AskExamples.cosine(new float[] {0, 0}, new float[] {1, 1})).isZero();
        assertThat(AskExampleService.trim("  x  ", 10)).isEqualTo("x");
        assertThat(AskExampleService.trim("abcdef", 3)).isEqualTo("abc");
        assertThat(AskExampleService.trim(" ", 3)).isNull();
        assertThat(AskExampleService.words("Show revenue by status, please")).isEqualTo("revenue statu");
    }
}
