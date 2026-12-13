package com.easybi.ai.dashboard;

import com.easybi.ai.RepairLoop.Invalid;
import com.easybi.ai.dashboard.DashboardAiApi.ChartSize;
import com.easybi.ai.dashboard.DashboardAiApi.Plan;
import com.easybi.ai.dashboard.DashboardLayout.Placed;
import com.easybi.dashboard.DashboardApi.Tile;
import com.easybi.query.QueryDefinition;
import com.easybi.query.QueryDefinition.Dimension;
import com.easybi.query.QueryDefinition.Measure;
import com.easybi.query.QueryDefinition.TimeGrain;
import com.easybi.dataset.DatasetModel.Aggregation;
import com.easybi.report.ReportApi.VisualType;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Plan validation, the dashboard layout and the visual a built chart is saved with. */
class DashboardAiUnitTest {

    private final JsonMapper json = JsonMapper.builder().build();

    // ---- plan -------------------------------------------------------------------------------------------------

    private Plan interpret(String answer) {
        return DashboardPlanner.interpret(json.readTree(answer), 2, 3);
    }

    @Test
    void aValidPlanIsReadWithDefaultsForUnknownVisualsAndSizes() {
        Plan plan = interpret("""
                {"title": "  Finance   overview ", "description": "Closed work orders",
                 "charts": [{"question": "Total amount", "visual": "kpi", "size": "SMALL"},
                            {"question": "Amount by state", "visual": "SANKEY", "size": "HUGE"},
                            {"question": "amount BY state", "visual": "BAR", "size": "LARGE"},
                            {"question": "  ", "visual": "BAR", "size": "LARGE"}]}""");
        assertThat(plan.title()).isEqualTo("Finance overview");
        assertThat(plan.description()).isEqualTo("Closed work orders");
        assertThat(plan.charts()).extracting(c -> c.question()).containsExactly("Total amount", "Amount by state");
        assertThat(plan.charts().get(0).visual()).isEqualTo(VisualType.KPI);
        assertThat(plan.charts().get(1).visual()).isEqualTo(VisualType.BAR);
        assertThat(plan.charts().get(1).size()).isEqualTo(ChartSize.MEDIUM);
        assertThat(plan.warnings()).singleElement().asString().contains("no known visual");
    }

    @Test
    void visualsWrittenAsObjectsOrEverydayNamesAreUnderstood() {
        Plan plan = DashboardPlanner.interpret(json.readTree("""
                {"title": "Finance", "description": "d",
                 "charts": [{"question": "a", "visual": {"type": "KPI"}, "size": {"type": "small"}},
                            {"question": "b", "visual": "KPI card", "size": "Large"},
                            {"question": "c", "visual": "line chart", "size": "MEDIUM"},
                            {"question": "d", "visual": "Stacked bar", "size": "MEDIUM"},
                            {"question": "e", "visual": "doughnut", "size": "MEDIUM"},
                            {"question": "f", "visual": "Column chart", "size": "MEDIUM"},
                            {"question": "g", "visual": "card", "size": "MEDIUM"}]}"""), 2, 8);
        assertThat(plan.charts()).extracting(c -> c.visual()).containsExactly(VisualType.KPI, VisualType.KPI,
                VisualType.LINE, VisualType.STACKED_BAR, VisualType.DONUT, VisualType.COLUMN, VisualType.KPI);
        assertThat(plan.charts()).extracting(c -> c.size()).containsExactly(ChartSize.SMALL, ChartSize.LARGE,
                ChartSize.MEDIUM, ChartSize.MEDIUM, ChartSize.MEDIUM, ChartSize.MEDIUM, ChartSize.MEDIUM);
        assertThat(plan.warnings()).isEmpty();
    }

    @Test
    void tooFewChartsOrNoTitleAreSentBackAndTooManyAreCut() {
        assertThatThrownBy(() -> interpret("{\"title\": \"T\", \"charts\": [{\"question\": \"q\"}]}"))
                .isInstanceOf(Invalid.class).hasMessageContaining("between 2 and 3").hasMessageContaining("1 was");
        assertThatThrownBy(() -> interpret("{\"charts\": []}")).isInstanceOf(Invalid.class)
                .hasMessageContaining("title");
        Plan plan = interpret("""
                {"title": "T", "charts": [{"question": "a", "visual": "BAR"}, {"question": "b", "visual": "BAR"},
                  {"question": "c", "visual": "BAR"}, {"question": "d", "visual": "BAR"}]}""");
        assertThat(plan.charts()).hasSize(3);
        assertThat(plan.warnings()).singleElement().asString().contains("only the first 3");
    }

    @Test
    void matricesAreUnderstoodUnderTheirEverydayNames() {
        Plan plan = DashboardPlanner.interpret(json.readTree("""
                {"title": "Finance", "description": "d",
                 "charts": [{"question": "a", "visual": "Matrix", "size": "LARGE"},
                            {"question": "b", "visual": "pivot table", "size": "LARGE"},
                            {"question": "c", "visual": "Cross-tab", "size": "LARGE"},
                            {"question": "d", "visual": "crosstab", "size": "LARGE"},
                            {"question": "e", "visual": "pivot", "size": "LARGE"}]}"""), 2, 8);
        assertThat(plan.charts()).extracting(c -> c.visual()).containsOnly(VisualType.MATRIX).hasSize(5);
        assertThat(plan.warnings()).isEmpty();
        assertThat(DashboardPlanner.system(LocalDate.of(2026, 12, 13), 4, 8)).contains("MATRIX for a cross-tab");
        assertThat(DashboardPlanner.SCHEMA.toString()).contains("MATRIX");
    }

    @Test
    void theSystemPromptStatesTheRangeTheDateAndTheSecurityRules() {
        String system = DashboardPlanner.system(LocalDate.of(2026, 12, 13), 4, 8);
        assertThat(system).contains("between 4 and 8 charts").contains("2026-12-13").contains("Never write SQL");
        assertThat(DashboardPlanner.SCHEMA.toString()).contains("question").contains("KPI").contains("LARGE");
    }

    // ---- layout -----------------------------------------------------------------------------------------------

    private static Placed chart(int ordinal, VisualType visual, ChartSize size) {
        return new Placed(ordinal, 100 + ordinal, visual, size);
    }

    @Test
    void kpisComeFirstThenChartsInTwoColumnsThenTables() {
        List<Tile> tiles = DashboardLayout.layout(List.of(
                chart(1, VisualType.TABLE, ChartSize.MEDIUM),
                chart(2, VisualType.KPI, ChartSize.SMALL),
                chart(3, VisualType.BAR, ChartSize.MEDIUM),
                chart(4, VisualType.KPI, ChartSize.SMALL),
                chart(5, VisualType.LINE, ChartSize.SMALL),
                chart(6, VisualType.KPI, ChartSize.SMALL),
                chart(7, VisualType.PIE, ChartSize.MEDIUM)));
        assertThat(tiles).extracting(Tile::id)
                .containsExactly("ai-2", "ai-4", "ai-6", "ai-3", "ai-5", "ai-7", "ai-1");
        // Three KPIs share the top row.
        assertThat(tiles.subList(0, 3)).extracting(Tile::x).containsExactly(0, 4, 8);
        assertThat(tiles.subList(0, 3)).allSatisfy(t -> {
            assertThat(t.y()).isZero();
            assertThat(t.w()).isEqualTo(4);
            assertThat(t.h()).isEqualTo(DashboardLayout.KPI_H);
        });
        // Two charts side by side, then the lone pie widened to the full row.
        assertThat(List.of(tiles.get(3).x(), tiles.get(3).y(), tiles.get(3).w())).containsExactly(0, 3, 6);
        assertThat(List.of(tiles.get(4).x(), tiles.get(4).y(), tiles.get(4).w())).containsExactly(6, 3, 6);
        assertThat(List.of(tiles.get(5).x(), tiles.get(5).y(), tiles.get(5).w())).containsExactly(0, 9, 12);
        // The table last, full width.
        assertThat(List.of(tiles.get(6).y(), tiles.get(6).w(), tiles.get(6).h())).containsExactly(15, 12, 8);
        assertThat(tiles).allSatisfy(t -> assertThat(t.reportId()).isNotNull());
    }

    @Test
    void largeChartsTakeAFullRowAndManyKpisWrapByFour() {
        List<Placed> charts = new ArrayList<>();
        for (int i = 1; i <= 5; i++) {
            charts.add(chart(i, VisualType.KPI, ChartSize.SMALL));
        }
        charts.add(chart(6, VisualType.BAR, ChartSize.MEDIUM));
        charts.add(chart(7, VisualType.LINE, ChartSize.LARGE));
        List<Tile> tiles = DashboardLayout.layout(charts);
        assertThat(tiles.subList(0, 4)).allSatisfy(t -> assertThat(t.w()).isEqualTo(3));
        assertThat(List.of(tiles.get(4).y(), tiles.get(4).w())).containsExactly(3, 12);
        // The bar waiting for a partner is widened before the large line.
        assertThat(List.of(tiles.get(5).id(), tiles.get(5).y(), tiles.get(5).w())).containsExactly("ai-6", 6, 12);
        assertThat(List.of(tiles.get(6).id(), tiles.get(6).y(), tiles.get(6).w(), tiles.get(6).h()))
                .containsExactly("ai-7", 12, 12, DashboardLayout.FULL_H);
    }

    @Test
    void aRetriedChartGoesBelowWithAFreeId() {
        List<Tile> existing = DashboardLayout.layout(List.of(chart(1, VisualType.KPI, ChartSize.SMALL),
                chart(2, VisualType.BAR, ChartSize.MEDIUM)));
        Tile kpi = DashboardLayout.append(existing, chart(1, VisualType.KPI, ChartSize.SMALL));
        assertThat(List.of(kpi.id(), kpi.y(), kpi.w())).containsExactly("ai-1-2", 9, 3);
        Tile table = DashboardLayout.append(existing, chart(3, VisualType.TABLE, ChartSize.SMALL));
        assertThat(List.of(table.id(), table.w(), table.h())).containsExactly("ai-3", 12, 8);
        Tile large = DashboardLayout.append(List.of(), chart(4, VisualType.AREA, ChartSize.LARGE));
        assertThat(List.of(large.y(), large.w())).containsExactly(0, 12);
        Tile half = DashboardLayout.append(List.of(), chart(5, VisualType.AREA, ChartSize.MEDIUM));
        assertThat(half.w()).isEqualTo(6);
    }

    // ---- visuals ----------------------------------------------------------------------------------------------

    private static QueryDefinition query(int dimensions, int measures) {
        List<Dimension> dims = new ArrayList<>();
        for (int i = 0; i < dimensions; i++) {
            dims.add(new Dimension("d" + i, i == 0 ? TimeGrain.MONTH : null));
        }
        List<Measure> ms = new ArrayList<>();
        for (int i = 0; i < measures; i++) {
            ms.add(new Measure("m" + i, Aggregation.SUM, null));
        }
        return new QueryDefinition(null, dims, ms, List.of(), List.of(), null);
    }

    @Test
    void aVisualIsUsedOnlyWhenTheQueryFitsIt() {
        assertThat(ChartVisuals.choose(VisualType.KPI, VisualType.BAR, query(0, 1))).isEqualTo(VisualType.KPI);
        assertThat(ChartVisuals.choose(VisualType.KPI, VisualType.LINE, query(1, 1))).isEqualTo(VisualType.LINE);
        assertThat(ChartVisuals.choose(VisualType.PIE, VisualType.KPI, query(2, 1))).isEqualTo(VisualType.TABLE);
        assertThat(ChartVisuals.choose(null, null, query(1, 2))).isEqualTo(VisualType.TABLE);
        assertThat(ChartVisuals.fits(VisualType.SCATTER, query(1, 2))).isTrue();
        assertThat(ChartVisuals.fits(VisualType.COMBO, query(1, 3))).isTrue();
        assertThat(ChartVisuals.fits(VisualType.DONUT, query(1, 1))).isTrue();
        assertThat(ChartVisuals.fits(VisualType.STACKED_BAR, query(3, 1))).isFalse();
        assertThat(ChartVisuals.fits(VisualType.TABLE, query(0, 0))).isFalse();
        assertThat(ChartVisuals.spec(VisualType.BAR).options()).containsEntry("v", 1).containsKey("title");
    }

    @Test
    void aMatrixNeedsADimensionAndAMeasureAndIsLaidOutLikeATable() {
        assertThat(ChartVisuals.fits(VisualType.MATRIX, query(2, 2))).isTrue();
        assertThat(ChartVisuals.fits(VisualType.MATRIX, query(1, 1))).isTrue();
        assertThat(ChartVisuals.fits(VisualType.MATRIX, query(0, 1))).isFalse();
        assertThat(ChartVisuals.fits(VisualType.MATRIX, query(2, 0))).isFalse();
        assertThat(ChartVisuals.fits(VisualType.MATRIX, query(7, 1))).isFalse();
        assertThat(ChartVisuals.choose(VisualType.MATRIX, VisualType.BAR, query(2, 1))).isEqualTo(VisualType.MATRIX);
        List<Tile> tiles = DashboardLayout.layout(List.of(chart(1, VisualType.MATRIX, ChartSize.MEDIUM),
                chart(2, VisualType.BAR, ChartSize.MEDIUM)));
        assertThat(tiles).extracting(Tile::id).containsExactly("ai-2", "ai-1");
        assertThat(List.of(tiles.get(1).w(), tiles.get(1).h())).containsExactly(12, DashboardLayout.TABLE_H);
        Tile appended = DashboardLayout.append(tiles, chart(3, VisualType.MATRIX, ChartSize.SMALL));
        assertThat(List.of(appended.w(), appended.h())).containsExactly(12, DashboardLayout.TABLE_H);
    }

    @Test
    void theNewerVisualsAreUnderstoodUnderTheirEverydayNamesAndThePromptNamesThem() {
        Plan plan = DashboardPlanner.interpret(json.readTree("""
                {"title": "Sales", "description": "d",
                 "charts": [{"question": "a", "visual": "Gauge", "size": "SMALL"},
                            {"question": "b", "visual": "funnel chart", "size": "MEDIUM"},
                            {"question": "c", "visual": "Tree map", "size": "MEDIUM"},
                            {"question": "d", "visual": "treemap", "size": "MEDIUM"},
                            {"question": "e", "visual": "Waterfall chart", "size": "MEDIUM"},
                            {"question": "f", "visual": "heat map", "size": "MEDIUM"},
                            {"question": "g", "visual": "Heatmap", "size": "MEDIUM"},
                            {"question": "h", "visual": "map", "size": "LARGE"},
                            {"question": "i", "visual": "choropleth", "size": "LARGE"},
                            {"question": "j", "visual": "Choropleth map", "size": "LARGE"},
                            {"question": "k", "visual": "world map", "size": "LARGE"},
                            {"question": "l", "visual": "dial", "size": "SMALL"}]}"""), 2, 12);
        assertThat(plan.charts()).extracting(c -> c.visual()).containsExactly(VisualType.GAUGE, VisualType.FUNNEL,
                VisualType.TREEMAP, VisualType.TREEMAP, VisualType.WATERFALL, VisualType.HEATMAP, VisualType.HEATMAP,
                VisualType.MAP, VisualType.MAP, VisualType.MAP, VisualType.MAP, VisualType.GAUGE);
        assertThat(plan.warnings()).isEmpty();
        assertThat(DashboardPlanner.VERSION).isEqualTo("dashboard-plan-3");
        assertThat(DashboardPlanner.system(LocalDate.of(2026, 12, 13), 4, 8)).contains("GAUGE for one number")
                .contains("FUNNEL for stages").contains("TREEMAP").contains("WATERFALL").contains("HEATMAP")
                .contains("MAP for a measure by country").contains("Only when the request asks for them");
        assertThat(DashboardPlanner.SCHEMA.toString()).contains("GAUGE").contains("WATERFALL").contains("MAP");
    }

    @Test
    void theNewerVisualsFitOnlyTheQueriesTheyCanDraw() {
        assertThat(ChartVisuals.fits(VisualType.GAUGE, query(0, 1))).isTrue();
        assertThat(ChartVisuals.fits(VisualType.GAUGE, query(0, 3))).isTrue();
        assertThat(ChartVisuals.fits(VisualType.GAUGE, query(0, 4))).isFalse();
        assertThat(ChartVisuals.fits(VisualType.GAUGE, query(1, 1))).isFalse();
        assertThat(ChartVisuals.fits(VisualType.FUNNEL, query(1, 1))).isTrue();
        assertThat(ChartVisuals.fits(VisualType.FUNNEL, query(2, 1))).isFalse();
        assertThat(ChartVisuals.fits(VisualType.FUNNEL, query(1, 2))).isFalse();
        assertThat(ChartVisuals.fits(VisualType.WATERFALL, query(1, 1))).isTrue();
        assertThat(ChartVisuals.fits(VisualType.WATERFALL, query(0, 1))).isFalse();
        assertThat(ChartVisuals.fits(VisualType.TREEMAP, query(1, 1))).isTrue();
        assertThat(ChartVisuals.fits(VisualType.TREEMAP, query(2, 1))).isTrue();
        assertThat(ChartVisuals.fits(VisualType.TREEMAP, query(3, 1))).isFalse();
        assertThat(ChartVisuals.fits(VisualType.HEATMAP, query(2, 1))).isTrue();
        assertThat(ChartVisuals.fits(VisualType.HEATMAP, query(1, 1))).isFalse();
        assertThat(ChartVisuals.fits(VisualType.HEATMAP, query(2, 2))).isFalse();
        assertThat(ChartVisuals.fits(VisualType.MAP, query(1, 1))).isTrue();
        assertThat(ChartVisuals.fits(VisualType.MAP, query(3, 1))).isTrue();
        assertThat(ChartVisuals.fits(VisualType.MAP, query(4, 1))).isFalse();
        assertThat(ChartVisuals.fits(VisualType.MAP, query(1, 0))).isFalse();
        // A planned visual that does not fit falls back to the answer's, then to a table.
        assertThat(ChartVisuals.choose(VisualType.HEATMAP, VisualType.BAR, query(1, 1))).isEqualTo(VisualType.BAR);
        assertThat(ChartVisuals.choose(VisualType.GAUGE, null, query(1, 1))).isEqualTo(VisualType.TABLE);
        List<Tile> tiles = DashboardLayout.layout(List.of(chart(1, VisualType.MAP, ChartSize.LARGE),
                chart(2, VisualType.GAUGE, ChartSize.SMALL)));
        assertThat(List.of(tiles.get(0).w(), tiles.get(0).h())).containsExactly(12, DashboardLayout.FULL_H);
    }
}
