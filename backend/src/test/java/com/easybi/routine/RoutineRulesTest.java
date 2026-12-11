package com.easybi.routine;

import com.easybi.dataset.DatasetModel.Aggregation;
import com.easybi.dataset.DatasetModel.DataKind;
import com.easybi.dataset.DatasetModel.FieldFormat;
import com.easybi.dataset.DatasetModel.FieldRole;
import com.easybi.query.QueryCompiler.AppliedSecurity;
import com.easybi.query.QueryCompiler.ResultColumn;
import com.easybi.query.QueryDefinition.TimeGrain;
import com.easybi.query.QueryResult;
import com.easybi.routine.RoutineApi.Frequency;
import com.easybi.routine.RoutineApi.Operator;
import com.easybi.routine.RoutineRules.NotEvaluable;
import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RoutineRulesTest {

    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");
    private static final ZoneId UTC = ZoneId.of("UTC");

    private static Instant at(String iso) {
        return Instant.parse(iso);
    }

    @Test
    void hourlyRunsAtTheGivenMinute() {
        LocalTime minute15 = LocalTime.of(0, 15);
        assertThat(RoutineRules.next(Frequency.HOURLY, minute15, null, UTC, at("2024-03-10T10:05:00Z")))
                .isEqualTo(at("2024-03-10T10:15:00Z"));
        assertThat(RoutineRules.next(Frequency.HOURLY, minute15, null, UTC, at("2024-03-10T10:15:00Z")))
                .as("strictly after").isEqualTo(at("2024-03-10T11:15:00Z"));
        assertThat(RoutineRules.next(Frequency.HOURLY, minute15, null, UTC, at("2024-03-10T23:20:00Z")))
                .isEqualTo(at("2024-03-11T00:15:00Z"));
    }

    @Test
    void dailyRunsAtTheLocalTimeOfTheZone() {
        LocalTime eight = LocalTime.of(8, 0);
        assertThat(RoutineRules.next(Frequency.DAILY, eight, null, BERLIN, at("2024-01-15T06:00:00Z")))
                .isEqualTo(at("2024-01-15T07:00:00Z"));
        assertThat(RoutineRules.next(Frequency.DAILY, eight, null, BERLIN, at("2024-01-15T07:00:00Z")))
                .isEqualTo(at("2024-01-16T07:00:00Z"));
        // Summer time: 08:00 in Berlin is 06:00 UTC.
        assertThat(RoutineRules.next(Frequency.DAILY, eight, null, BERLIN, at("2024-07-01T12:00:00Z")))
                .isEqualTo(at("2024-07-02T06:00:00Z"));
        // 02:30 does not exist on 2024-03-31 in Berlin: it moves forward to 03:30 (01:30 UTC).
        assertThat(RoutineRules.next(Frequency.DAILY, LocalTime.of(2, 30), null, BERLIN,
                at("2024-03-30T23:00:00Z"))).isEqualTo(at("2024-03-31T01:30:00Z"));
    }

    @Test
    void weeklyRunsOnTheDay() {
        LocalTime nine = LocalTime.of(9, 0);
        // 2024-03-13 is a Wednesday.
        assertThat(RoutineRules.next(Frequency.WEEKLY, nine, DayOfWeek.FRIDAY, UTC, at("2024-03-13T10:00:00Z")))
                .isEqualTo(at("2024-03-15T09:00:00Z"));
        assertThat(RoutineRules.next(Frequency.WEEKLY, nine, DayOfWeek.WEDNESDAY, UTC, at("2024-03-13T08:00:00Z")))
                .isEqualTo(at("2024-03-13T09:00:00Z"));
        assertThat(RoutineRules.next(Frequency.WEEKLY, nine, DayOfWeek.WEDNESDAY, UTC, at("2024-03-13T09:00:00Z")))
                .isEqualTo(at("2024-03-20T09:00:00Z"));
    }

    private static ResultColumn measure(String name, Aggregation aggregation) {
        return new ResultColumn(name, "L " + name, FieldRole.MEASURE, DataKind.NUMBER, FieldFormat.NUMBER, false,
                name, aggregation, null);
    }

    private static final ResultColumn MONTH = new ResultColumn("d__month", "D", FieldRole.DIMENSION, DataKind.DATE,
            FieldFormat.DATE, false, "d", null, TimeGrain.MONTH);
    private static final ResultColumn STATUS = new ResultColumn("status", "Status", FieldRole.DIMENSION,
            DataKind.TEXT, FieldFormat.TEXT, false, "status", null, null);

    private static List<Object> row(Object... cells) {
        return new ArrayList<>(Arrays.asList(cells));
    }

    @Test
    void observesOneValuePerResult() {
        List<ResultColumn> kpi = List.of(measure("sum", Aggregation.SUM), measure("avg", Aggregation.AVG));
        assertThat(RoutineRules.observe(kpi, List.of(row(new BigDecimal("12.5"), 3L)), false, "sum"))
                .isEqualByComparingTo("12.5");
        assertThat(RoutineRules.observe(kpi, List.of(), false, "sum")).isEqualByComparingTo("0");
        assertThatThrownBy(() -> RoutineRules.observe(kpi, List.of(), false, "avg")).isInstanceOf(NotEvaluable.class)
                .hasMessageContaining("no rows");
        assertThatThrownBy(() -> RoutineRules.observe(kpi, List.of(row(1L, null)), false, "avg"))
                .hasMessageContaining("no numeric value");
        assertThatThrownBy(() -> RoutineRules.observe(kpi, List.of(row(1L, 2L)), false, "gone"))
                .hasMessageContaining("no longer has the measure 'gone'");

        List<ResultColumn> series = List.of(STATUS, MONTH, measure("sum", Aggregation.SUM),
                measure("avg", Aggregation.AVG));
        List<List<Object>> rows = List.of(row("A", "2024-01-01", 5L, 1L), row("A", "2024-02-01", 7L, 2L),
                row("B", "2024-02-01", 3L, 9L));
        assertThat(RoutineRules.observe(series, rows, false, "sum")).as("latest period, summed")
                .isEqualByComparingTo("10");
        assertThatThrownBy(() -> RoutineRules.observe(series, rows, false, "avg"))
                .hasMessageContaining("several rows");
        assertThat(RoutineRules.observe(List.of(MONTH, measure("avg", Aggregation.AVG)),
                List.of(row("2024-01-01", 4L), row("2024-02-01", 6L)), false, "avg")).isEqualByComparingTo("6");

        List<ResultColumn> grouped = List.of(STATUS, measure("count", Aggregation.COUNT));
        List<List<Object>> groups = List.of(row("A", 2L), row("B", null), row("C", 5L));
        assertThat(RoutineRules.observe(grouped, groups, false, "count")).isEqualByComparingTo("7");
        assertThatThrownBy(() -> RoutineRules.observe(grouped, groups, true, "count"))
                .hasMessageContaining("several rows");
    }

    @Test
    void conditions() {
        BigDecimal ten = BigDecimal.TEN;
        assertThat(RoutineRules.met(Operator.GT, ten, new BigDecimal("10.01"), null)).isTrue();
        assertThat(RoutineRules.met(Operator.GT, ten, ten, null)).isFalse();
        assertThat(RoutineRules.met(Operator.GTE, ten, ten, null)).isTrue();
        assertThat(RoutineRules.met(Operator.LT, ten, new BigDecimal("9"), null)).isTrue();
        assertThat(RoutineRules.met(Operator.LTE, ten, ten, null)).isTrue();
        assertThat(RoutineRules.met(Operator.LTE, ten, new BigDecimal("11"), null)).isFalse();
        assertThat(RoutineRules.met(Operator.CHANGE_PCT_GT, ten, new BigDecimal("120"), new BigDecimal("100")))
                .isTrue();
        assertThat(RoutineRules.met(Operator.CHANGE_PCT_GT, ten, new BigDecimal("110"), new BigDecimal("100")))
                .isFalse();
        assertThat(RoutineRules.met(Operator.CHANGE_PCT_GT, ten, new BigDecimal("120"), null))
                .as("first run").isFalse();
        assertThat(RoutineRules.met(Operator.CHANGE_PCT_LT, new BigDecimal("-10"), new BigDecimal("80"),
                new BigDecimal("100"))).isTrue();
        assertThat(RoutineRules.met(Operator.CHANGE_PCT_LT, new BigDecimal("-10"), new BigDecimal("5"),
                BigDecimal.ZERO)).as("from 0").isFalse();

        assertThat(RoutineRules.describe(Operator.GT, new BigDecimal("1000"))).isEqualTo("above 1,000");
        assertThat(RoutineRules.describe(Operator.GTE, ten)).isEqualTo("at or above 10");
        assertThat(RoutineRules.describe(Operator.LT, ten)).isEqualTo("below 10");
        assertThat(RoutineRules.describe(Operator.LTE, ten)).isEqualTo("at or below 10");
        assertThat(RoutineRules.describe(Operator.CHANGE_PCT_GT, ten)).contains("more than 10%");
        assertThat(RoutineRules.describe(Operator.CHANGE_PCT_LT, ten)).contains("less than 10%");
    }

    @Test
    void digestsNameTheRowsAndOneRowValues() {
        AppliedSecurity none = new AppliedSecurity(List.of(), List.of(), false, null);
        QueryResult one = new QueryResult(1L, List.of(STATUS, measure("n", Aggregation.COUNT)),
                List.of(row("A", 1234L)), 1, false, List.of(), none, null, 1, OffsetDateTime.now());
        assertThat(RoutineRunner.digest("Orders", one)).isEqualTo("“Orders” returned 1 row. L n: 1,234.");
        QueryResult many = new QueryResult(1L, List.of(STATUS), List.of(row("A"), row("B")), 2, true, List.of(),
                none, null, 1, OffsetDateTime.now());
        assertThat(RoutineRunner.digest("Orders", many)).isEqualTo("“Orders” returned 2 rows (more existed).");
    }
}
