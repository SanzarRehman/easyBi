package com.easybi.profile;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ColumnProfilerTest {

    @Test
    void distinctEstimatesScaleOnlyUniqueLookingSampledColumns() {
        assertThat(ColumnProfiler.estimate(null, 10, true, 100L)).isNull();
        assertThat(ColumnProfiler.estimate(5L, 10, false, 100L)).as("not sampled: exact").isEqualTo(5L);
        assertThat(ColumnProfiler.estimate(9L, 10, true, 1000L)).isEqualTo(900L);
        assertThat(ColumnProfiler.estimate(3L, 10, true, 1000L)).as("low cardinality: kept").isEqualTo(3L);
        assertThat(ColumnProfiler.estimate(9L, 10, true, null)).isEqualTo(9L);
        assertThat(ColumnProfiler.estimate(0L, 0, true, 1000L)).isZero();
        assertThat(ColumnProfiler.estimate(9L, 10, true, 5L)).isEqualTo(9L);
    }

    @Test
    void onlyNumbersAndDatesHaveMinAndMax() {
        assertThat(ColumnProfiler.orderable("numeric(10,2)")).isTrue();
        assertThat(ColumnProfiler.orderable("timestamp without time zone")).isTrue();
        assertThat(ColumnProfiler.orderable("date")).isTrue();
        assertThat(ColumnProfiler.orderable("text")).isFalse();
        assertThat(ColumnProfiler.orderable("boolean")).isFalse();
    }

    @Test
    void propertiesAreClamped() {
        ProfileProperties defaults = new ProfileProperties(null, null, null, null, null, null, null);
        assertThat(defaults.sampleRows()).isEqualTo(10_000);
        assertThat(defaults.maxColumns()).isEqualTo(60);
        assertThat(defaults.maxValueLength()).isEqualTo(100);
        ProfileProperties extreme = new ProfileProperties(1, 0, 0, 0, 0, 5000, 0);
        assertThat(extreme.sampleRows()).isEqualTo(10);
        assertThat(extreme.statementTimeoutSeconds()).isEqualTo(1);
        assertThat(extreme.maxColumns()).isEqualTo(1);
        assertThat(extreme.topValues()).isEqualTo(1);
        assertThat(extreme.maxValueLength()).as("fits the 200-character column").isEqualTo(199);
        assertThat(extreme.maxTablesPerJob()).isEqualTo(1);
    }
}
