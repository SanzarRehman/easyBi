package com.easybi.dataset;

import com.easybi.common.ApiException;
import com.easybi.dataset.DatasetModel.Aggregation;
import com.easybi.dataset.DatasetModel.CalculatedField;
import com.easybi.dataset.DatasetModel.DatasetField;
import com.easybi.dataset.DatasetModel.FieldFormat;
import com.easybi.dataset.DatasetModel.FieldRole;
import com.easybi.dataset.DatasetModel.Hierarchy;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Dataset hierarchies: what a drill path may list, and what happens to one whose fields went away. */
class HierarchiesTest {

    private static DatasetField dim(String name) {
        return new DatasetField(name, "t", name, name, null, FieldRole.DIMENSION, Aggregation.NONE, FieldFormat.TEXT,
                "text");
    }

    private static final List<DatasetField> FIELDS = List.of(dim("category"), dim("subcategory"), dim("product"),
            new DatasetField("amount", "t", "amount", "Amount", null, FieldRole.MEASURE, Aggregation.SUM,
                    FieldFormat.NUMBER, "numeric"));
    private static final List<CalculatedField> CALCULATED = List.of(new CalculatedField("bucket", "Bucket", null,
            "[category]", FieldRole.DIMENSION, Aggregation.NONE, FieldFormat.TEXT));

    private static List<Hierarchy> one(String name, String... levels) {
        return List.of(new Hierarchy(name, List.of(levels)));
    }

    @Test
    void validHierarchiesAreTrimmedAndKept() {
        List<Hierarchy> result = Hierarchies.validate(List.of(
                new Hierarchy("  Products ", List.of("category", "subcategory", "product")),
                new Hierarchy("Buckets", List.of("bucket", "product"))), FIELDS, CALCULATED);
        assertThat(result).containsExactly(new Hierarchy("Products", List.of("category", "subcategory", "product")),
                new Hierarchy("Buckets", List.of("bucket", "product")));
        assertThat(Hierarchies.validate(null, FIELDS, CALCULATED)).isEmpty();
        assertThat(Hierarchies.validate(List.of(), FIELDS, CALCULATED)).isEmpty();
    }

    @Test
    void badHierarchiesAreRefused() {
        assertThatThrownBy(() -> Hierarchies.validate(one(" ", "category", "product"), FIELDS, CALCULATED))
                .isInstanceOf(ApiException.class).hasMessageContaining("needs a name");
        assertThatThrownBy(() -> Hierarchies.validate(one("x".repeat(61), "category", "product"), FIELDS,
                CALCULATED)).hasMessageContaining("needs a name");
        assertThatThrownBy(() -> Hierarchies.validate(one("P", "category"), FIELDS, CALCULATED))
                .hasMessageContaining("2 to 6 levels");
        assertThatThrownBy(() -> Hierarchies.validate(one("P", "category", "nope"), FIELDS, CALCULATED))
                .hasMessageContaining("not a field of this dataset");
        assertThatThrownBy(() -> Hierarchies.validate(one("P", "category", "amount"), FIELDS, CALCULATED))
                .hasMessageContaining("is a measure");
        assertThatThrownBy(() -> Hierarchies.validate(one("P", "category", "category"), FIELDS, CALCULATED))
                .hasMessageContaining("twice");
        assertThatThrownBy(() -> Hierarchies.validate(List.of(new Hierarchy("P", List.of("category", "product")),
                new Hierarchy("p", List.of("subcategory", "product"))), FIELDS, CALCULATED))
                .hasMessageContaining("Two hierarchies are named");
        assertThatThrownBy(() -> Hierarchies.validate(Collections.singletonList(null), FIELDS, CALCULATED))
                .hasMessageContaining("needs a name");
        assertThatThrownBy(() -> Hierarchies.validate(List.of(new Hierarchy("P",
                java.util.Arrays.asList("category", null))), FIELDS, CALCULATED))
                .hasMessageContaining("'null', which is not a field");
        List<Hierarchy> many = new ArrayList<>();
        for (int i = 0; i < 21; i++) {
            many.add(new Hierarchy("h" + i, List.of("category", "product")));
        }
        assertThatThrownBy(() -> Hierarchies.validate(many, FIELDS, CALCULATED)).hasMessageContaining("at most 20");
        List<String> seven = List.of("a", "b", "c", "d", "e", "f", "g");
        assertThatThrownBy(() -> Hierarchies.validate(List.of(new Hierarchy("P", seven)), FIELDS, CALCULATED))
                .hasMessageContaining("2 to 6 levels");
    }

    @Test
    void keptHierarchiesWhoseFieldsAreGoneAreDroppedWithAWarning() {
        List<Hierarchy> current = List.of(new Hierarchy("Products", List.of("category", "product")),
                new Hierarchy("Old", List.of("category", "removed")));
        List<String> warnings = new ArrayList<>();
        assertThat(Hierarchies.keep(current, FIELDS, CALCULATED, warnings))
                .containsExactly(new Hierarchy("Products", List.of("category", "product")));
        assertThat(warnings).singleElement().asString().contains("Hierarchy 'Old' was removed");
        assertThat(Hierarchies.keep(null, FIELDS, CALCULATED, warnings)).isEmpty();
    }

    @Test
    void aHierarchyNeverHoldsNullLevels() {
        assertThat(new Hierarchy("P", null).levels()).isEmpty();
    }
}
