package com.easybi.export;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SheetNamesTest {

    @Test
    void namesAreSafeShortAndUnique() {
        SheetNames names = new SheetNames();
        assertThat(names.next("About")).isEqualTo("About");
        assertThat(names.next("about")).as("case does not make a name unique").isEqualTo("about (2)");
        assertThat(names.next("Sales: 2024 [EU]/Q1?*")).isEqualTo("Sales 2024 EU Q1");
        assertThat(names.next("'quoted'")).isEqualTo("quoted");
        assertThat(names.next("   ")).isEqualTo("Sheet");
        assertThat(names.next(null)).isEqualTo("Sheet (2)");
        String longName = "Revenue by region and product category over time";
        String first = names.next(longName);
        assertThat(first).hasSize(31).isEqualTo(longName.substring(0, 31).strip());
        String second = names.next(longName);
        assertThat(second).hasSizeLessThanOrEqualTo(31).endsWith(" (2)");
        assertThat(names.next(longName)).endsWith(" (3)");
    }

    @Test
    void cleanDropsControlCharactersAndTrailingApostrophes() {
        assertThat(SheetNames.clean("a\tb\u0001c")).isEqualTo("a b c");
        assertThat(SheetNames.clean("x".repeat(30) + "'yy")).isEqualTo("x".repeat(30));
    }
}
