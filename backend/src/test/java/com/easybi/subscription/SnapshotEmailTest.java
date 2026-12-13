package com.easybi.subscription;

import com.easybi.dataset.DatasetModel.DataKind;
import com.easybi.export.Snapshot;
import com.easybi.export.XlsxTestSupport;
import com.easybi.report.ReportApi.VisualSpec;
import com.easybi.report.ReportApi.VisualType;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SnapshotEmailTest {

    private static Snapshot.Tile kpi() {
        return new Snapshot.Tile("k", "Revenue", new VisualSpec(VisualType.KPI, Map.of()), XlsxTestSupport.result(
                List.of(XlsxTestSupport.measure("total__sum", "Total")),
                List.of(new ArrayList<>(List.of(new BigDecimal("1234567.891")))), false, List.of()), null, null);
    }

    private static Snapshot.Tile table(int rows) {
        List<List<Object>> data = new ArrayList<>();
        for (int i = 0; i < rows; i++) {
            data.add(new ArrayList<>(java.util.Arrays.asList("<b>R" + i + "</b>", "****" + i, i % 2 == 0,
                    "2024-01-0" + (1 + i % 9) + " 00:00:00", i == 0 ? null : (long) i)));
        }
        return new Snapshot.Tile("t", "By region & <type>", new VisualSpec(VisualType.BAR, Map.of()),
                XlsxTestSupport.result(List.of(XlsxTestSupport.dimension("region", "Region", DataKind.TEXT),
                        XlsxTestSupport.masked("card", "Card"), XlsxTestSupport.dimension("ok", "", DataKind.BOOLEAN),
                        XlsxTestSupport.dimension("day", "Day", DataKind.DATE),
                        XlsxTestSupport.measure("n", "Count")), data, false, List.of()), null, null);
    }

    @Test
    void rendersKpisTablesTextAndErrorsEscaped() {
        Snapshot s = new Snapshot(Snapshot.Kind.DASHBOARD, 3, "Sales <script>", 2, List.of("Region is North"),
                List.of(kpi(), table(25), new Snapshot.Tile("x", "Notes", null, null, null, "# Hello\n\nSecond *para*"),
                        new Snapshot.Tile("e", "Secret", null, null, "No access: hidden", null),
                        new Snapshot.Tile("z", "Empty", null, XlsxTestSupport.result(List.of(
                                XlsxTestSupport.measure("n", "N")), List.of(), false, List.of()), null, null)));
        SnapshotEmail.Rendered r = SnapshotEmail.render(s, "Weekly", "https://bi.example.com/dashboards/3?a=1&b=2",
                "2024-03-10 08:00 UTC", "You subscribed.");
        assertThat(r.subject()).isEqualTo("Weekly");
        assertThat(r.html()).contains("Sales &lt;script&gt;").doesNotContain("<script>")
                .contains("1,234,567.89").contains("By region &amp; &lt;type&gt;").contains("&lt;b&gt;R0&lt;/b&gt;")
                .contains("****3").contains("Yes").contains("No").contains("2024-01-01<").contains("—")
                .contains("Showing the first 20 rows").contains("Hello").contains("Second para")
                .contains("Not available: No access: hidden").contains("No data.")
                .contains("href=\"https://bi.example.com/dashboards/3?a=1&amp;b=2\"")
                .contains("Region is North").contains("You subscribed.").doesNotContain("R20");
        assertThat(r.text()).contains("Total: 1,234,567.89").contains("Region | Card | ok | Day | Count")
                .contains("(first 20 rows)").contains("Open in EasyBI: https://bi.example.com/dashboards/3?a=1&b=2")
                .contains("Filters: Region is North");
    }

    @Test
    void aReportWithoutLinkOrFilters() {
        Snapshot s = new Snapshot(Snapshot.Kind.REPORT, 1, "Revenue", 1, List.of(), List.of(table(2)));
        SnapshotEmail.Rendered r = SnapshotEmail.render(s, "Revenue", null, "now", "Footer");
        assertThat(r.html()).doesNotContain("Open in EasyBI").doesNotContain("Filters:").doesNotContain("Showing");
        assertThat(r.text()).startsWith("Revenue\nReport, data as of now");
        assertThat(SnapshotEmail.esc(null)).isEmpty();
        assertThat(SnapshotEmail.esc("a'\"")).isEqualTo("a&#39;&quot;");
        assertThat(SnapshotEmail.value(XlsxTestSupport.dimension("t", "T", DataKind.TEXT), "x".repeat(300)))
                .hasSize(201);
        assertThat(SnapshotEmail.value(XlsxTestSupport.measure("m", "M"), 2.5d)).isEqualTo("2.5");
    }

    @Test
    void oneRowOfMeasuresIsAKpiEvenOnAnotherVisual() {
        Snapshot.Tile t = kpi();
        Snapshot.Tile bar = new Snapshot.Tile("k", "Revenue", new VisualSpec(VisualType.BAR, Map.of()), t.result(),
                null, null);
        assertThat(SnapshotEmail.kpi(bar, bar.result())).isTrue();
        assertThat(SnapshotEmail.kpi(table(1), table(1).result())).isFalse();
    }
}
