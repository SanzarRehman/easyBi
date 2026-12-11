package com.easybi.query;

import com.easybi.dataset.DatasetModel.Aggregation;
import com.easybi.dataset.DatasetModel.DataKind;
import com.easybi.dataset.DatasetModel.FieldFormat;
import com.easybi.dataset.DatasetModel.FieldRole;
import com.easybi.dataset.FieldSuggester;
import com.easybi.dataset.FieldSuggester.Suggestion;
import com.easybi.query.RelativeDates.Period;
import com.easybi.query.RelativeDates.Range;
import java.time.LocalDate;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Relative date periods, field suggestions and type mapping. */
class SemanticUnitTest {

    private static Range range(Period period) {
        // A Thursday in the middle of Q2.
        return RelativeDates.range(period, LocalDate.of(2026, 5, 14));
    }

    private static Range of(String from, String to) {
        return new Range(LocalDate.parse(from), LocalDate.parse(to));
    }

    @Test
    void relativePeriodsAreHalfOpenDateRanges() {
        assertThat(range(Period.TODAY)).isEqualTo(of("2026-05-14", "2026-05-15"));
        assertThat(range(Period.YESTERDAY)).isEqualTo(of("2026-05-13", "2026-05-14"));
        assertThat(range(Period.LAST_7_DAYS)).isEqualTo(of("2026-05-08", "2026-05-15"));
        assertThat(range(Period.LAST_30_DAYS)).isEqualTo(of("2026-04-15", "2026-05-15"));
        assertThat(range(Period.LAST_90_DAYS)).isEqualTo(of("2026-02-14", "2026-05-15"));
        assertThat(range(Period.LAST_12_MONTHS)).isEqualTo(of("2025-05-15", "2026-05-15"));
        assertThat(range(Period.THIS_WEEK)).isEqualTo(of("2026-05-11", "2026-05-18"));
        assertThat(range(Period.THIS_MONTH)).isEqualTo(of("2026-05-01", "2026-06-01"));
        assertThat(range(Period.THIS_QUARTER)).isEqualTo(of("2026-04-01", "2026-07-01"));
        assertThat(range(Period.THIS_YEAR)).isEqualTo(of("2026-01-01", "2027-01-01"));
        assertThat(range(Period.PREVIOUS_WEEK)).isEqualTo(of("2026-05-04", "2026-05-11"));
        assertThat(range(Period.PREVIOUS_MONTH)).isEqualTo(of("2026-04-01", "2026-05-01"));
        assertThat(range(Period.PREVIOUS_QUARTER)).isEqualTo(of("2026-01-01", "2026-04-01"));
        assertThat(range(Period.PREVIOUS_YEAR)).isEqualTo(of("2025-01-01", "2026-01-01"));
        assertThat(RelativeDates.range(Period.PREVIOUS_QUARTER, LocalDate.of(2026, 2, 1)))
                .as("crosses the year").isEqualTo(of("2025-10-01", "2026-01-01"));
    }

    @Test
    void numericNonKeyColumnsBecomeMeasuresEverythingElseDimensions() {
        assertThat(FieldSuggester.suggest("total_amount", "numeric(12,2)", Set.of()))
                .isEqualTo(new Suggestion(FieldRole.MEASURE, Aggregation.SUM, FieldFormat.CURRENCY));
        assertThat(FieldSuggester.suggest("quantity", "integer", Set.of()))
                .isEqualTo(new Suggestion(FieldRole.MEASURE, Aggregation.SUM, FieldFormat.NUMBER));
        assertThat(FieldSuggester.suggest("discount_pct", "real", Set.of()))
                .isEqualTo(new Suggestion(FieldRole.MEASURE, Aggregation.AVG, FieldFormat.PERCENT));
        assertThat(FieldSuggester.suggest("customer_id", "bigint", Set.of()).role()).isEqualTo(FieldRole.DIMENSION);
        assertThat(FieldSuggester.suggest("EmployeeId", "integer", Set.of()).role()).isEqualTo(FieldRole.DIMENSION);
        assertThat(FieldSuggester.suggest("line_no", "integer", Set.of("line_no")).role())
                .as("primary key column").isEqualTo(FieldRole.DIMENSION);
        assertThat(FieldSuggester.suggest("order_date", "date", Set.of()))
                .isEqualTo(new Suggestion(FieldRole.DIMENSION, Aggregation.NONE, FieldFormat.DATE));
        assertThat(FieldSuggester.suggest("status", "character varying(20)", Set.of()))
                .isEqualTo(new Suggestion(FieldRole.DIMENSION, Aggregation.NONE, FieldFormat.TEXT));
    }

    @Test
    void namesAndLabelsAreDerivedFromColumns() {
        assertThat(FieldSuggester.fieldName("EmployeeId")).isEqualTo("employee_id");
        assertThat(FieldSuggester.fieldName("odd/name")).isEqualTo("odd_name");
        assertThat(FieldSuggester.fieldName("2024 sales")).isEqualTo("f_2024_sales");
        assertThat(FieldSuggester.fieldName("___")).isEqualTo("field");
        assertThat(FieldSuggester.fieldName("x".repeat(100))).hasSize(63);
        assertThat(FieldSuggester.label("total_amount")).isEqualTo("Total Amount");
        assertThat(FieldSuggester.label("joinedOn")).isEqualTo("Joined On");
        assertThat(FieldSuggester.label("customer_id")).isEqualTo("Customer ID");
        assertThat(FieldSuggester.alias("a".repeat(60))).hasSize(40);
    }

    @Test
    void sourceTypesMapToLogicalTypes() {
        assertThat(DataKind.of("numeric(12,2)")).isEqualTo(DataKind.NUMBER);
        assertThat(DataKind.of("double precision")).isEqualTo(DataKind.NUMBER);
        assertThat(DataKind.of("timestamp with time zone")).isEqualTo(DataKind.TIMESTAMP);
        assertThat(DataKind.of("date")).isEqualTo(DataKind.DATE);
        assertThat(DataKind.of("boolean")).isEqualTo(DataKind.BOOLEAN);
        assertThat(DataKind.of("integer[]")).isEqualTo(DataKind.TEXT);
        assertThat(DataKind.of("uuid")).isEqualTo(DataKind.TEXT);
        assertThat(DataKind.of(null)).isEqualTo(DataKind.TEXT);
        assertThat(DataKind.TIMESTAMP.temporal()).isTrue();
        assertThat(DataKind.NUMBER.temporal()).isFalse();
    }
}
