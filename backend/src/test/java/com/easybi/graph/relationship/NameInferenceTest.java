package com.easybi.graph.relationship;

import com.easybi.graph.relationship.NameInference.Candidate;
import com.easybi.graph.relationship.NameInference.Column;
import com.easybi.graph.relationship.NameInference.Table;
import com.easybi.graph.relationship.RelationshipModel.Cardinality;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class NameInferenceTest {

    private static Table table(long id, String name, List<Column> columns, List<String> pk, Set<String> unique,
                               Set<String> fk) {
        return new Table(id, "test/s/" + name, "s", name, false, columns, pk, unique, fk);
    }

    private static Column col(String name, String type) {
        return new Column(name, type);
    }

    @Test
    void columnSuffixMatchesATableName() {
        Table customer = table(1, "customers", List.of(col("id", "integer"), col("name", "text")), List.of("id"),
                Set.of("id"), Set.of());
        Table order = table(2, "orders", List.of(col("id", "integer"), col("customer_id", "integer"),
                col("note", "text")), List.of("id"), Set.of("id"), Set.of());
        List<Candidate> candidates = NameInference.infer(List.of(customer, order), 10);
        assertThat(candidates).hasSize(1);
        Candidate c = candidates.getFirst();
        assertThat(c.source().name()).isEqualTo("orders");
        assertThat(c.target().name()).isEqualTo("customers");
        assertThat(c.rule()).isEqualTo("COLUMN_SUFFIX_MATCHES_TABLE");
        assertThat(c.confidence()).as("same type, singular form").isEqualTo(0.75);
        assertThat(c.cardinality()).isEqualTo(Cardinality.MANY_TO_ONE);
    }

    @Test
    void camundaStyleNamesAndUniqueColumns() {
        Table procdef = table(1, "ACT_RE_PROCDEF", List.of(col("ID_", "varchar(64)")), List.of("ID_"), Set.of("ID_"),
                Set.of());
        Table execution = table(2, "ACT_RU_EXECUTION", List.of(col("ID_", "varchar(64)"),
                col("PROC_DEF_ID_", "varchar(64)")), List.of("ID_"), Set.of("ID_", "PROC_DEF_ID_"), Set.of());
        List<Candidate> candidates = NameInference.infer(List.of(procdef, execution), 10);
        assertThat(candidates).singleElement().satisfies(c -> {
            assertThat(c.sourceColumn().name()).isEqualTo("PROC_DEF_ID_");
            assertThat(c.matchedName()).isEqualTo("proc_def");
            assertThat(c.cardinality()).isEqualTo(Cardinality.ONE_TO_ONE);
        });
    }

    @Test
    void specificKeyNamesForeignKeysTypesAndCompetitionAndTheCap() {
        Table employee = table(1, "employee", List.of(col("employee_no", "integer")), List.of("employee_no"),
                Set.of(), Set.of());
        Table badge = table(2, "badge", List.of(col("id", "bigint"), col("employee_no", "bigint")), List.of("id"),
                Set.of(), Set.of());
        Table timesheet = table(3, "timesheet", List.of(col("id", "int"), col("employee_no", "integer"),
                col("badge_id", "text")), List.of("id"), Set.of(), Set.of("employee_no"));
        List<Candidate> candidates = NameInference.infer(List.of(employee, badge, timesheet), 10);
        assertThat(candidates).singleElement().satisfies(c -> {
            assertThat(c.source().name()).isEqualTo("badge");
            assertThat(c.rule()).isEqualTo("SAME_NAME_KEY");
            assertThat(c.confidence()).as("different type names").isEqualTo(0.65);
        });

        Table a = table(10, "item", List.of(col("id", "int")), List.of("id"), Set.of(), Set.of());
        Table b = table(11, "items", List.of(col("id", "int")), List.of("id"), Set.of(), Set.of());
        Table user = table(12, "basket", List.of(col("id", "int"), col("item_id", "int")), List.of("id"), Set.of(),
                Set.of());
        List<Candidate> competing = NameInference.infer(List.of(a, b, user), 10);
        assertThat(competing).hasSize(2).allSatisfy(c -> assertThat(c.competingTargets()).isEqualTo(2));
        assertThat(competing).extracting(Candidate::confidence).containsExactlyInAnyOrder(0.65, 0.60);
        assertThat(NameInference.infer(List.of(a, b, user), 1)).hasSize(1);
    }

    @Test
    void sameNameMatchesNeedAnUnambiguousKeyAndNoCopiesAndUniqueColumnsAreTargets() {
        // A unique (non-primary-key) column is a target too.
        Table product = table(1, "product", List.of(col("id", "int"), col("sku", "text"), col("label", "text")),
                List.of("id"), Set.of("id", "sku"), Set.of());
        Table line = table(2, "line", List.of(col("id", "int"), col("product_sku", "text"), col("sku", "text")),
                List.of("id"), Set.of("id"), Set.of());
        assertThat(NameInference.infer(List.of(product, line), 10)).extracting(c -> c.sourceColumn().name())
                .containsExactly("product_sku", "sku");

        // legacy_id is the key of two tables: ambiguous, so no same-name match.
        Table a = table(10, "alpha_migration", List.of(col("legacy_id", "text")), List.of("legacy_id"), Set.of(),
                Set.of());
        Table b = table(11, "beta_migration", List.of(col("legacy_id", "text")), List.of("legacy_id"), Set.of(),
                Set.of());
        Table user = table(12, "gamma", List.of(col("id", "int"), col("legacy_id", "text")), List.of("id"),
                Set.of(), Set.of());
        assertThat(NameInference.infer(List.of(a, b, user), 10)).isEmpty();

        // A copy of a table (most columns the same) is not joined to it by name; nor is a key to a key.
        List<Column> columns = List.of(col("id", "int"), col("legacy_id", "text"), col("name", "text"),
                col("status", "text"));
        Table original = table(20, "account", columns, List.of("id"), Set.of(), Set.of());
        Table copy = table(21, "account_migration", columns, List.of("legacy_id"), Set.of(), Set.of());
        assertThat(NameInference.copies(original, copy)).isTrue();
        assertThat(NameInference.infer(List.of(original, copy), 10)).isEmpty();
        Table keyed = table(22, "account_extra", List.of(col("legacy_id", "text"), col("note", "text")),
                List.of("legacy_id"), Set.of(), Set.of());
        assertThat(NameInference.copies(original, keyed)).isFalse();
        assertThat(NameInference.infer(List.of(copy, keyed), 10)).isEmpty();

        // Names that are not identifiers match with a low confidence, under the default floor of 0.5.
        Table registry = table(30, "registry", List.of(col("process_key", "text")), List.of("process_key"), Set.of(),
                Set.of());
        Table task = table(31, "task", List.of(col("id", "int"), col("process_key", "text")), List.of("id"),
                Set.of(), Set.of());
        assertThat(NameInference.infer(List.of(registry, task), 10)).singleElement()
                .satisfies(c -> assertThat(c.confidence()).isEqualTo(0.45));
        assertThat(NameInference.infer(List.of(registry, task), 10, 0.5)).isEmpty();
        assertThat(NameInference.idLike("legacy_id")).isTrue();
        assertThat(NameInference.idLike("employee_no")).isTrue();
        assertThat(NameInference.idLike("process_key")).isFalse();
    }

    @Test
    void helpers() {
        assertThat(NameInference.baseName("customer_id", "id")).isEqualTo("customer");
        assertThat(NameInference.baseName("customerid", "id")).isEqualTo("customer");
        assertThat(NameInference.baseName("id", "id")).isNull();
        assertThat(NameInference.baseName("status", "id")).isNull();
        assertThat(NameInference.singular("categories")).isEqualTo("category");
        assertThat(NameInference.singular("address")).isEqualTo("address");
        assertThat(NameInference.singular("bus")).isEqualTo("bus");
        assertThat(NameInference.entityNames("act_hi_task_inst")).contains("acthitaskinst", "taskinst");
        assertThat(NameInference.normalize("__X_Y__")).isEqualTo("x_y");
    }

    @Test
    void signaturesIgnoreDirectionAndKeysAreValid() {
        String one = RelationshipModel.signature("t/a", List.of("x"), "t/b", List.of("id"));
        String other = RelationshipModel.signature("t/b", List.of("id"), "t/a", List.of("x"));
        assertThat(one).isEqualTo(other).hasSize(64);
        assertThat(RelationshipModel.signature("t/a", List.of("y"), "t/b", List.of("id"))).isNotEqualTo(one);
        String key = RelationshipModel.key("Order Lines!", List.of("Product-ID"),
                "a_really_long_table_name_beyond_twenty", one);
        assertThat(key).matches("[a-z][a-z0-9_.-]{0,79}").startsWith("rel.order_lines.product_id.");
        assertThat(RelationshipModel.slug("***")).isEqualTo("x");
        assertThat(Cardinality.MANY_TO_ONE.reversed()).isEqualTo(Cardinality.ONE_TO_MANY);
        assertThat(Cardinality.ONE_TO_MANY.reversed()).isEqualTo(Cardinality.MANY_TO_ONE);
        assertThat(Cardinality.ONE_TO_ONE.reversed()).isEqualTo(Cardinality.ONE_TO_ONE);
    }
}
