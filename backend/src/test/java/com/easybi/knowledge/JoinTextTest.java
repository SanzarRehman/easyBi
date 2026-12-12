package com.easybi.knowledge;

import com.easybi.common.ApiException;
import com.easybi.knowledge.JoinText.Parsed;
import com.easybi.knowledge.JoinText.Side;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JoinTextTest {

    @Test
    void readsTablesWithAndWithoutSchemasAndQuotedNames() {
        Parsed p = JoinText.parse(" orders.customer_id = sales.customer . id ");
        assertThat(p.left()).isEqualTo(new Side(null, "orders", List.of("customer_id")));
        assertThat(p.right()).isEqualTo(new Side("sales", "customer", List.of("id")));

        Parsed quoted = JoinText.parse("\"Order Lines\".\"Order Id\" = act_ru_task.id_");
        assertThat(quoted.left()).isEqualTo(new Side(null, "Order Lines", List.of("Order Id")));
        assertThat(quoted.right().columns()).containsExactly("id_");
    }

    @Test
    void readsSeveralColumnsInPairingOrder() {
        Parsed p = JoinText.parse("s.a.(x, y) = b.(\"X 1\",y2)");
        assertThat(p.left()).isEqualTo(new Side("s", "a", List.of("x", "y")));
        assertThat(p.right()).isEqualTo(new Side(null, "b", List.of("X 1", "y2")));
    }

    @Test
    void refusesWhatItCannotRead() {
        assertThatThrownBy(() -> JoinText.parse(null)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> JoinText.parse("  ")).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> JoinText.parse("a.b")).hasMessageContaining("exactly one '='");
        assertThatThrownBy(() -> JoinText.parse("a.b = c.d = e.f")).hasMessageContaining("exactly one '='");
        assertThatThrownBy(() -> JoinText.parse("a = c.d")).hasMessageContaining("Could not read 'a'");
        assertThatThrownBy(() -> JoinText.parse("a.(x, y) = c.d")).hasMessageContaining("same number");
        assertThatThrownBy(() -> JoinText.parse("a.(x, 1y) = c.(d, e)")).hasMessageContaining("column list");
        assertThatThrownBy(() -> JoinText.parse("a.b; drop table x = c.d")).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> JoinText.parse("a.b = c." + "d".repeat(1000))).hasMessageContaining("too long");
    }

    @Test
    void readinessScoreWeighsCoverageReviewProfilingAndJoins() {
        assertThat(KnowledgeService.score(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0)).isEqualTo(5);
        assertThat(KnowledgeService.score(10, 10, 10, 10, 100, 100, 100, 8, 8, 5, 0)).isEqualTo(100);
        assertThat(KnowledgeService.score(10, 10, 10, 0, 100, 100, 0, 8, 4, 5, 5)).as("20 + 15 + 10 + 7.5 + 2.5").isEqualTo(55);
    }
}
