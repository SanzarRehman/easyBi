package com.easybi.feed;

import com.easybi.dataset.DatasetModel.Aggregation;
import com.easybi.dataset.DatasetModel.DataKind;
import com.easybi.dataset.DatasetModel.FieldFormat;
import com.easybi.dataset.DatasetModel.FieldRole;
import com.easybi.feed.InsightAnalyzer.Analysis;
import com.easybi.feed.InsightAnalyzer.Finding;
import com.easybi.feed.InsightAnalyzer.Kind;
import com.easybi.query.QueryCompiler.ResultColumn;
import com.easybi.query.QueryDefinition.TimeGrain;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class InsightAnalyzerTest {

    private static final BigDecimal TEN = BigDecimal.TEN;

    private static ResultColumn period(TimeGrain grain) {
        return new ResultColumn("day__" + grain.name().toLowerCase(), "Day", FieldRole.DIMENSION, DataKind.DATE,
                FieldFormat.DATE, false, "day", null, grain);
    }

    private static ResultColumn dimension(String name) {
        return new ResultColumn(name, name, FieldRole.DIMENSION, DataKind.TEXT, FieldFormat.TEXT, false, name, null,
                null);
    }

    private static ResultColumn measure(String name, Aggregation aggregation) {
        return new ResultColumn(name, "Label " + name, FieldRole.MEASURE, DataKind.NUMBER, FieldFormat.NUMBER, false,
                name, aggregation, null);
    }

    private static List<Object> row(Object... cells) {
        return new ArrayList<>(Arrays.asList(cells));
    }

    private static BigDecimal n(String value) {
        return new BigDecimal(value);
    }

    @Test
    void comparesTheLastCompletePeriodWithTheOneBefore() {
        List<ResultColumn> columns = List.of(period(TimeGrain.MONTH), measure("tasks", Aggregation.COUNT),
                measure("amount", Aggregation.SUM));
        List<List<Object>> rows = List.of(
                row("2024-01-01", 10L, n("100.00")),
                row("2024-02-01", 12L, n("105.00")),
                row("2024-03-01", 99L, n("1.00")));  // the current, incomplete month is ignored
        Analysis a = InsightAnalyzer.analyze(columns, rows, false, LocalDate.of(2024, 3, 10), TEN, Map.of());

        assertThat(a.timeSeries()).isTrue();
        assertThat(a.totals()).isEmpty();
        assertThat(a.findings()).hasSize(1);
        Finding f = a.findings().getFirst();
        assertThat(f.kind()).isEqualTo(Kind.CHANGE);
        assertThat(f.measure()).isEqualTo("tasks");
        assertThat(f.current()).isEqualByComparingTo("12");
        assertThat(f.previous()).isEqualByComparingTo("10");
        assertThat(f.changePct()).isEqualByComparingTo("20.0");
        assertThat(f.period()).isEqualTo("February 2024");
        assertThat(f.previousPeriod()).isEqualTo("January 2024");
        assertThat(f.comparison()).isEqualTo("month over month");
        assertThat(f.periodKey()).isEqualTo("2024-02-01/MONTH");
        assertThat(InsightEngine.title(f)).isEqualTo("Label tasks up 20% month over month");
        assertThat(InsightEngine.facts("Tasks", f))
                .isEqualTo("Label tasks in “Tasks” was 12 in February 2024, compared with 10 in January "
                        + "2024 (+20%).");
    }

    @Test
    void theThresholdIsInclusiveAndWorksBothWays() {
        List<ResultColumn> columns = List.of(period(TimeGrain.WEEK), measure("x", Aggregation.SUM));
        // 2024-03-04 and 2024-02-26 are Mondays; today is in the week of 2024-03-11.
        Analysis down = InsightAnalyzer.analyze(columns, List.of(row("2024-02-26", n("50")), row("2024-03-04",
                n("45"))), false, LocalDate.of(2024, 3, 13), TEN, Map.of());
        assertThat(down.findings()).singleElement().satisfies(f -> {
            assertThat(f.changePct()).isEqualByComparingTo("-10.0");
            assertThat(InsightEngine.title(f)).isEqualTo("Label x down 10% week over week");
            assertThat(f.period()).isEqualTo("the week of 4 Mar 2024");
            assertThat(InsightEngine.severity(f)).isEqualTo(FeedApi.Severity.INFO);
        });
        Analysis small = InsightAnalyzer.analyze(columns, List.of(row("2024-02-26", n("50")), row("2024-03-04",
                n("46"))), false, LocalDate.of(2024, 3, 13), TEN, Map.of());
        assertThat(small.findings()).isEmpty();
    }

    @Test
    void missingPeriodsCountAsZeroOnlyForAdditiveMeasures() {
        LocalDate today = LocalDate.of(2024, 4, 2);
        List<ResultColumn> sum = List.of(period(TimeGrain.MONTH), measure("x", Aggregation.SUM));
        // March is missing: 0 now, compared with 40 in February.
        Analysis drop = InsightAnalyzer.analyze(sum, List.of(row("2024-02-01", n("40"))), false, today, TEN,
                Map.of());
        assertThat(drop.findings()).singleElement().satisfies(f -> {
            assertThat(f.current()).isEqualByComparingTo("0");
            assertThat(f.changePct()).isEqualByComparingTo("-100.0");
            assertThat(InsightEngine.severity(f)).isEqualTo(FeedApi.Severity.WARNING);
        });
        List<ResultColumn> avg = List.of(period(TimeGrain.MONTH), measure("x", Aggregation.AVG));
        assertThat(InsightAnalyzer.analyze(avg, List.of(row("2024-02-01", n("40"))), false, today, TEN, Map.of())
                .findings()).isEmpty();
        // Truncated results never assume missing periods are empty.
        assertThat(InsightAnalyzer.analyze(sum, List.of(row("2024-02-01", n("40"))), true, today, TEN, Map.of())
                .findings()).isEmpty();
        // From 0 there is no percentage.
        assertThat(InsightAnalyzer.analyze(sum, List.of(row("2024-03-01", n("40"))), false, today, TEN, Map.of())
                .findings()).isEmpty();
    }

    @Test
    void recordsNeedThreeEarlierPeriods() {
        List<ResultColumn> columns = List.of(period(TimeGrain.QUARTER), measure("x", Aggregation.MAX));
        List<List<Object>> high = List.of(row("2023-01-01", n("5")), row("2023-04-01", n("6")),
                row("2023-07-01", n("7")), row("2023-10-01", n("7.5")));
        Analysis a = InsightAnalyzer.analyze(columns, high, false, LocalDate.of(2024, 2, 1), TEN, Map.of());
        assertThat(a.findings()).singleElement().satisfies(f -> {
            assertThat(f.kind()).isEqualTo(Kind.RECORD_HIGH);
            assertThat(f.previous()).isEqualByComparingTo("7");
            assertThat(f.period()).isEqualTo("Q4 2023");
            assertThat(f.comparedPeriods()).isEqualTo(4);
            assertThat(InsightEngine.title(f)).isEqualTo("Label x reached an all-time high");
            assertThat(InsightEngine.facts("R", f)).contains("was 7.5 in Q4 2023, the highest of the 4 periods")
                    .contains("previous high: 7");
        });
        List<List<Object>> low = List.of(row("2020-01-01", n("60")), row("2021-01-01", n("50")),
                row("2022-01-01", n("40")), row("2023-01-01", n("39")));
        Analysis l = InsightAnalyzer.analyze(List.of(period(TimeGrain.YEAR), measure("x", Aggregation.SUM)),
                low, false, LocalDate.of(2024, 6, 1), TEN, Map.of());
        assertThat(l.findings()).extracting(Finding::kind).containsExactly(Kind.RECORD_LOW).as("2.5% is no change");
        assertThat(InsightEngine.title(l.findings().getFirst())).isEqualTo("Label x fell to an all-time low");
        assertThat(InsightEngine.facts("R", l.findings().getFirst())).contains("the lowest of the 4 periods");
        assertThat(InsightAnalyzer.analyze(columns, high.subList(1, 4), false, LocalDate.of(2024, 2, 1), TEN,
                Map.of()).findings()).as("two earlier periods only").isEmpty();
    }

    @Test
    void daysAndMaskedColumns() {
        ResultColumn masked = new ResultColumn("m", "M", FieldRole.MEASURE, DataKind.NUMBER, FieldFormat.NUMBER, true,
                "m", Aggregation.COUNT, null);
        List<ResultColumn> columns = List.of(period(TimeGrain.DAY), masked, measure("x", Aggregation.COUNT));
        Analysis a = InsightAnalyzer.analyze(columns, List.of(row("2024-05-01", 1L, 10L), row("2024-05-02", 9L,
                20L), row("bad", 1L, 1L), row(null, 1L, 1L)), false, LocalDate.of(2024, 5, 3), TEN, Map.of());
        assertThat(a.findings()).singleElement().satisfies(f -> {
            assertThat(f.measure()).isEqualTo("x");
            assertThat(f.comparison()).isEqualTo("day over day");
            assertThat(f.period()).isEqualTo("2 May 2024");
            assertThat(f.changePct()).isEqualByComparingTo("100.0");
        });
        assertThat(InsightAnalyzer.comparison(TimeGrain.QUARTER)).isEqualTo("quarter over quarter");
        assertThat(InsightAnalyzer.comparison(TimeGrain.YEAR)).isEqualTo("year over year");
        assertThat(InsightAnalyzer.periodLabel(LocalDate.of(2024, 1, 1), TimeGrain.YEAR)).isEqualTo("2024");
    }

    @Test
    void snapshotsCompareTotalsWithTheLastCheck() {
        LocalDate today = LocalDate.of(2024, 6, 1);
        List<ResultColumn> kpi = List.of(measure("revenue", Aggregation.SUM), measure("avg", Aggregation.AVG));
        Analysis first = InsightAnalyzer.analyze(kpi, List.of(row(n("150"), n("3.5"))), false, today, TEN, null);
        assertThat(first.timeSeries()).isFalse();
        assertThat(first.findings()).isEmpty();
        assertThat(first.totals()).containsOnlyKeys("revenue", "avg");

        Map<String, List<BigDecimal>> history = Map.of("revenue", List.of(n("120"), n("110"), n("100")),
                "avg", List.of(n("3.4")));
        Analysis later = InsightAnalyzer.analyze(kpi, List.of(row(n("150"), n("3.5"))), false, today, TEN, history);
        assertThat(later.findings()).extracting(Finding::kind).containsExactly(Kind.CHANGE, Kind.RECORD_HIGH);
        Finding change = later.findings().getFirst();
        assertThat(change.changePct()).isEqualByComparingTo("25.0");
        assertThat(change.periodKey()).isEqualTo("2024-06-01/CHECK");
        assertThat(InsightEngine.title(change)).isEqualTo("Label revenue up 25% since the last check");
        assertThat(InsightEngine.facts("KPI", change)).isEqualTo("Label revenue in “KPI” is 150, compared "
                + "with 120 at the last check (+25%).");
        assertThat(InsightEngine.facts("KPI", later.findings().get(1))).contains("above every earlier check");

        Analysis low = InsightAnalyzer.analyze(kpi, List.of(row(n("90"), null)), false, today, TEN, history);
        assertThat(low.findings()).extracting(Finding::kind).containsExactly(Kind.CHANGE, Kind.RECORD_LOW);
        assertThat(InsightEngine.facts("KPI", low.findings().get(1))).contains("below every earlier check");
        assertThat(low.totals()).containsOnlyKeys("revenue");
    }

    @Test
    void snapshotsOfGroupedResultsSumOnlySumsAndCounts() {
        List<ResultColumn> grouped = List.of(dimension("status"), measure("revenue", Aggregation.SUM),
                measure("buyers", Aggregation.COUNT_DISTINCT), measure("orders", Aggregation.COUNT));
        List<List<Object>> rows = List.of(row("OPEN", n("10.5"), 3L, 2), row("DONE", n("4.5"), 2L, null));
        Analysis a = InsightAnalyzer.analyze(grouped, rows, false, LocalDate.of(2024, 6, 1), TEN, Map.of());
        assertThat(a.totals()).containsOnlyKeys("revenue", "orders");
        assertThat(a.totals().get("revenue")).isEqualByComparingTo("15.0");
        assertThat(a.totals().get("orders")).isEqualByComparingTo("2");
        assertThat(InsightAnalyzer.analyze(grouped, rows, true, LocalDate.of(2024, 6, 1), TEN, Map.of()).totals())
                .as("truncated").isEmpty();
        assertThat(InsightAnalyzer.analyze(grouped, List.of(), false, LocalDate.of(2024, 6, 1), TEN, Map.of())
                .totals()).isEmpty();
        assertThat(InsightAnalyzer.analyze(List.of(measure("x", Aggregation.SUM)), List.of(), false,
                LocalDate.of(2024, 6, 1), TEN, Map.of()).totals()).as("no single row").isEmpty();
    }

    @Test
    void periodsNumbersAndFormatting() {
        LocalDate day = LocalDate.of(2024, 8, 15);
        assertThat(InsightAnalyzer.periodStart(day, TimeGrain.DAY)).isEqualTo(day);
        assertThat(InsightAnalyzer.periodStart(day, TimeGrain.WEEK)).isEqualTo(LocalDate.of(2024, 8, 12));
        assertThat(InsightAnalyzer.periodStart(day, TimeGrain.MONTH)).isEqualTo(LocalDate.of(2024, 8, 1));
        assertThat(InsightAnalyzer.periodStart(day, TimeGrain.QUARTER)).isEqualTo(LocalDate.of(2024, 7, 1));
        assertThat(InsightAnalyzer.periodStart(day, TimeGrain.YEAR)).isEqualTo(LocalDate.of(2024, 1, 1));
        assertThat(InsightAnalyzer.minus(LocalDate.of(2024, 7, 1), TimeGrain.QUARTER))
                .isEqualTo(LocalDate.of(2024, 4, 1));
        assertThat(InsightAnalyzer.minus(LocalDate.of(2024, 1, 1), TimeGrain.YEAR)).isEqualTo(LocalDate.of(2023, 1, 1));

        assertThat(InsightAnalyzer.number(5)).isEqualByComparingTo("5");
        assertThat(InsightAnalyzer.number((short) 2)).isEqualByComparingTo("2");
        assertThat(InsightAnalyzer.number(2.5d)).isEqualByComparingTo("2.5");
        assertThat(InsightAnalyzer.number(1.5f)).isEqualByComparingTo("1.5");
        assertThat(InsightAnalyzer.number(Double.NaN)).isNull();
        assertThat(InsightAnalyzer.number(Float.POSITIVE_INFINITY)).isNull();
        assertThat(InsightAnalyzer.number(new java.math.BigInteger("7"))).isEqualByComparingTo("7");
        assertThat(InsightAnalyzer.number("12")).isNull();
        assertThat(InsightAnalyzer.date("2024-01-05T10:00:00Z")).isEqualTo(LocalDate.of(2024, 1, 5));
        assertThat(InsightAnalyzer.date("2024-13-45")).isNull();

        assertThat(InsightAnalyzer.format(n("1234567.891"))).isEqualTo("1,234,567.89");
        assertThat(InsightAnalyzer.format(null)).isEqualTo("–");
        assertThat(InsightAnalyzer.formatPct(n("-2.50"))).isEqualTo("2.5%");
        assertThat(InsightAnalyzer.formatPct(n("5.0"))).isEqualTo("5%");
        assertThat(InsightAnalyzer.formatPct(n("18.4"))).isEqualTo("18%");
        assertThat(InsightAnalyzer.changePct(n("1"), null)).isNull();
    }
}
