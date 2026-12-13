package com.easybi.export;

import com.easybi.query.QueryDefinition.Filter;
import com.easybi.query.QueryDefinition.Operator;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class FilterTextTest {

    @Test
    void describesEveryOperator() {
        assertThat(FilterText.describe(new Filter("region", Operator.EQ, List.of("North")))).isEqualTo("region = North");
        assertThat(FilterText.describe("Region", Operator.NEQ, List.of("N"))).isEqualTo("Region ≠ N");
        assertThat(FilterText.describe("R", Operator.IN, List.of("A", "B"))).isEqualTo("R is A, B");
        assertThat(FilterText.describe("R", Operator.NOT_IN, List.of("A"))).isEqualTo("R is not A");
        assertThat(FilterText.describe("X", Operator.GT, List.of(1))).isEqualTo("X > 1");
        assertThat(FilterText.describe("X", Operator.GTE, List.of(1))).isEqualTo("X ≥ 1");
        assertThat(FilterText.describe("X", Operator.LT, List.of(1))).isEqualTo("X < 1");
        assertThat(FilterText.describe("X", Operator.LTE, List.of(1))).isEqualTo("X ≤ 1");
        assertThat(FilterText.describe("D", Operator.BETWEEN, List.of("2024-01-01", "2024-12-31")))
                .isEqualTo("D between 2024-01-01 and 2024-12-31");
        assertThat(FilterText.describe("D", Operator.BETWEEN, List.of("x"))).isEqualTo("D between x");
        assertThat(FilterText.describe("N", Operator.CONTAINS, List.of("ac"))).isEqualTo("N contains ac");
        assertThat(FilterText.describe("N", Operator.STARTS_WITH, List.of("A"))).isEqualTo("N starts with A");
        assertThat(FilterText.describe("N", Operator.IS_NULL, null)).isEqualTo("N is empty");
        assertThat(FilterText.describe("N", Operator.IS_NOT_NULL, List.of())).isEqualTo("N is not empty");
        assertThat(FilterText.describe("D", Operator.RELATIVE_DATE, List.of("LAST_7_DAYS")))
                .isEqualTo("D in LAST_7_DAYS");
        assertThat(FilterText.describe(null, null, null)).isEqualTo("?");
    }

    @Test
    void longListsAreShortened() {
        List<Object> values = new ArrayList<>();
        for (int i = 1; i <= 13; i++) {
            values.add(i);
        }
        assertThat(FilterText.describe("N", Operator.IN, values)).isEqualTo("N is 1, 2, 3, 4, 5, 6, 7, 8, 9, 10 and 3 more");
    }
}
