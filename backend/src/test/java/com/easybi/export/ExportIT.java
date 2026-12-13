package com.easybi.export;

import com.easybi.SemanticTestSupport;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import static org.assertj.core.api.Assertions.assertThat;

/** Excel exports of reports and dashboards: typed cells, the caller's security, filters, selections and caps. */
class ExportIT extends SemanticTestSupport {

    private final DataFormatter formatter = new DataFormatter();

    private Map<String, Object> accounts() {
        return Map.of("workspaceId", workspace, "name", unique("Accounts"), "tables",
                List.of(Map.of("alias", "account", "tableId", tableId("sales", "account"))));
    }

    private Map<String, Object> accountReport(long dataset, String name, List<Map<String, Object>> dimensions,
                                              List<Map<String, Object>> measures) {
        Map<String, Object> body = new HashMap<>();
        body.put("workspaceId", workspace);
        body.put("name", name);
        body.put("datasetId", dataset);
        body.put("visual", Map.of("type", "TABLE", "options", Map.of()));
        body.put("query", Map.of("dimensions", dimensions, "measures", measures,
                "sort", List.of(Map.of("field", "account_number", "direction", "ASC"))));
        return body;
    }

    private XSSFWorkbook xlsx(MvcTestResult result) {
        assertThat(result).hasStatusOk();
        assertThat(result.getResponse().getContentType())
                .isEqualTo("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        return XlsxTestSupport.read(result.getResponse().getContentAsByteArray());
    }

    private List<List<String>> cells(XSSFSheet sheet) {
        List<List<String>> rows = new ArrayList<>();
        sheet.forEach(row -> {
            List<String> cells = new ArrayList<>();
            row.forEach(cell -> cells.add(formatter.formatCellValue(cell)));
            rows.add(cells);
        });
        return rows;
    }

    private static String text(MvcTestResult result) {
        return new String(result.getResponse().getContentAsByteArray(), StandardCharsets.ISO_8859_1);
    }

    @Test
    void aReportExportHasTypedCellsAndOnlyWhatTheCallerMaySee() throws Exception {
        long ds = createDataset(admin, accounts());
        long report = publishedReport(accountReport(ds, unique("Accounts"),
                List.of(Map.of("field", "region"), Map.of("field", "account_number")),
                List.of(Map.of("field", "balance", "aggregation", "SUM"))));
        long region = attribute(unique("region"));
        rowPolicy("sales", "account", "region", region);
        columnPolicy("sales", "account", "account_number", "MASK_LAST4");
        MockHttpSession analyst = member("VIEWER", "ANALYST");
        setValues(userId(analyst), region, List.of("NORTH"));

        MvcTestResult result = post(analyst, "/api/reports/" + report + "/export.xlsx", Map.of());
        assertThat(result.getResponse().getHeader("Content-Disposition")).startsWith("attachment;")
                .contains(".xlsx");
        try (XSSFWorkbook book = xlsx(result)) {
            assertThat(book.getNumberOfSheets()).isEqualTo(2);
            List<List<String>> about = cells(book.getSheet("About"));
            assertThat(about).anySatisfy(r -> assertThat(r).containsExactly("Report", book.getSheetName(1)));
            assertThat(about).anySatisfy(r -> assertThat(r.getFirst()).isEqualTo("Exported by"));
            XSSFSheet data = book.getSheetAt(1);
            List<List<String>> rows = cells(data);
            assertThat(rows.getFirst()).containsExactly("Region", "Account Number", "Balance");
            assertThat(rows).hasSize(4);
            assertThat(rows.subList(1, 4)).allSatisfy(r -> {
                assertThat(r.getFirst()).isEqualTo("NORTH");
                assertThat(r.get(1)).doesNotContain("1111222233334444").doesNotContain("5555");
            });
            assertThat(data.getRow(1).getCell(2).getCellType()).isEqualTo(CellType.NUMERIC);
            List<Double> balances = new ArrayList<>();
            for (int r = 1; r <= 3; r++) {
                balances.add(data.getRow(r).getCell(2).getNumericCellValue());
            }
            assertThat(balances).containsExactlyInAnyOrder(100d, 200d, 300d);
            assertThat(data.getRow(1).getCell(1).getCellType()).isEqualTo(CellType.STRING);
        }
        assertThat(text(result)).doesNotContain("SOUTH");
        assertThat(countAudit("REPORT_EXPORTED", report)).isEqualTo(1);

        // Administrators are exempt from the row policy: every row.
        try (XSSFWorkbook book = xlsx(post(admin, "/api/reports/" + report + "/export.xlsx", null))) {
            assertThat(book.getSheetAt(1).getLastRowNum()).isEqualTo(5);
        }
        MockHttpSession outsider = member(null, "ANALYST");
        assertThat(post(outsider, "/api/reports/" + report + "/export.xlsx", Map.of())).hasStatus(404);
    }

    @Test
    void hiddenColumnsAreNeverExported() throws Exception {
        long ds = createDataset(admin, accounts());
        long balances = publishedReport(accountReport(ds, unique("Balances"),
                List.of(Map.of("field", "account_number")), List.of(Map.of("field", "balance", "aggregation", "SUM"))));
        long numbers = publishedReport(accountReport(ds, unique("Numbers"),
                List.of(Map.of("field", "account_number")), List.of(Map.of("aggregation", "COUNT"))));
        long dash = id(post(admin, "/api/dashboards", Map.of("workspaceId", workspace, "name", unique("Accounts"),
                "layout", Map.of("tiles", List.of(
                        Map.of("id", "a", "type", "REPORT", "reportId", balances, "x", 0, "y", 0, "w", 6, "h", 4),
                        Map.of("id", "b", "type", "REPORT", "reportId", numbers, "x", 6, "y", 0, "w", 6, "h", 4)))
        )), 201);
        assertThat(post(admin, "/api/dashboards/" + dash + "/publish", Map.of())).hasStatus(204);
        columnPolicy("sales", "account", "balance", "HIDE");
        MockHttpSession analyst = member("VIEWER", "ANALYST");

        assertThat(post(analyst, "/api/reports/" + balances + "/export.xlsx", Map.of()))
                .as("as running: a report on a hidden field is refused").hasStatus(403);
        MvcTestResult result = post(analyst, "/api/dashboards/" + dash + "/export.xlsx", Map.of());
        try (XSSFWorkbook book = xlsx(result)) {
            assertThat(book.getNumberOfSheets()).isEqualTo(3);
            List<List<String>> balanceSheet = cells(book.getSheetAt(1));
            assertThat(balanceSheet).hasSize(1);
            assertThat(balanceSheet.getFirst().getFirst()).startsWith("This visual could not be exported");
            List<List<String>> numberSheet = cells(book.getSheetAt(2));
            assertThat(numberSheet.getFirst()).containsExactly("Account Number", "Row Count");
            assertThat(numberSheet).hasSize(6);
            assertThat(cells(book.getSheet("About"))).anySatisfy(r -> assertThat(r.get(1)).startsWith("Not exported"));
            for (int i = 0; i < book.getNumberOfSheets(); i++) {
                List<List<String>> sheet = cells(book.getSheetAt(i));
                assertThat(sheet.getFirst()).doesNotContain("Balance");
                assertThat(sheet.toString()).doesNotContain("500").doesNotContain("400");
            }
        }
        assertThat(countAudit("DASHBOARD_EXPORTED", dash)).isEqualTo(1);
    }

    @Test
    void dashboardExportsFollowFiltersSelectionsDrillsAndOneTile() throws Exception {
        long ds = createDataset(admin, ordersDataset("LEFT"));
        long byStatus = publishedReport(report(workspace, ds, unique("By status"), "BAR"));
        long monthly = publishedReport(monthlyOrders(ds, unique("Monthly")));
        Map<String, Object> body = new HashMap<>();
        body.put("workspaceId", workspace);
        body.put("name", unique("Sales"));
        body.put("layout", Map.of("tiles", List.of(
                Map.of("id", "a", "type", "REPORT", "reportId", byStatus, "x", 0, "y", 0, "w", 6, "h", 4,
                        "titleOverride", "Orders"),
                Map.of("id", "b", "type", "REPORT", "reportId", byStatus, "x", 6, "y", 0, "w", 6, "h", 4,
                        "titleOverride", "Orders"),
                Map.of("id", "c", "type", "REPORT", "reportId", monthly, "x", 0, "y", 4, "w", 12, "h", 4),
                Map.of("id", "note", "type", "TEXT", "markdown", "Hi", "x", 0, "y", 8, "w", 12, "h", 1))));
        body.put("filters", List.of(Map.of("id", "f", "label", "Status", "field", "status", "operator", "IN",
                "values", List.of())));
        long dash = id(post(admin, "/api/dashboards", body), 201);

        try (XSSFWorkbook book = xlsx(post(admin, "/api/dashboards/" + dash + "/export.xlsx", null))) {
            assertThat(book.getNumberOfSheets()).isEqualTo(4);
            assertThat(book.getSheetName(1)).isEqualTo("Orders");
            assertThat(book.getSheetName(2)).isEqualTo("Orders (2)");
            assertThat(cells(book.getSheet("About"))).anySatisfy(r -> assertThat(r).containsExactly("Filters", "None"));
            assertThat(cells(book.getSheet("Orders"))).hasSize(4);
        }

        Map<String, Object> view = new HashMap<>();
        view.put("filters", List.of(Map.of("id", "f", "label", "Status", "field", "status", "operator", "IN",
                "values", List.of("COMPLETED", "OPEN"))));
        view.put("crossFilters", List.of(Map.of("sourceTileId", "a", "filters", List.of(Map.of("field", "status",
                "operator", "EQ", "values", List.of("COMPLETED"))))));
        view.put("drills", List.of(Map.of("tileId", "c", "field", "order_date", "timeGrain", "QUARTER")));
        try (XSSFWorkbook book = xlsx(post(admin, "/api/dashboards/" + dash + "/export.xlsx", view))) {
            List<List<String>> about = cells(book.getSheet("About"));
            assertThat(about).anySatisfy(r -> assertThat(r).containsExactly("Filter", "Status is COMPLETED, OPEN"));
            assertThat(about).anySatisfy(r -> assertThat(r.get(1)).isEqualTo("Selection on Orders: status = COMPLETED"));
            assertThat(about).anySatisfy(r -> assertThat(r.get(1)).startsWith("Drill: order_date by quarter on"));
            assertThat(cells(book.getSheet("Orders"))).as("the selection's own tile: both statuses").hasSize(3);
            assertThat(cells(book.getSheet("Orders (2)"))).as("filtered by the selection on a").hasSize(2);
            List<List<String>> quarters = cells(book.getSheetAt(3));
            assertThat(quarters.getFirst().getFirst()).containsIgnoringCase("quarter");
        }

        view.put("tileId", "b");
        try (XSSFWorkbook book = xlsx(post(admin, "/api/dashboards/" + dash + "/export.xlsx", view))) {
            assertThat(book.getNumberOfSheets()).isEqualTo(2);
            assertThat(book.getSheetName(1)).isEqualTo("Orders");
        }
        view.put("tileId", "note");
        assertThat(post(admin, "/api/dashboards/" + dash + "/export.xlsx", view)).hasStatus(404);
        assertThat(countAudit("DASHBOARD_EXPORTED", dash)).isEqualTo(3);
        MockHttpSession viewer = member("VIEWER", "VIEWER");
        assertThat(post(viewer, "/api/dashboards/" + dash + "/export.xlsx", Map.of()))
                .as("viewers only get published dashboards").hasStatus(404);
    }

    @Test
    void aCappedResultSaysSo() throws Exception {
        long ds = createDataset(admin, ordersDataset("LEFT"));
        Map<String, Object> body = report(workspace, ds, unique("Two"), "TABLE");
        body.put("query", Map.of("dimensions", List.of(Map.of("field", "status")),
                "measures", List.of(Map.of("field", "total_amount")), "limit", 2,
                "sort", List.of(Map.of("field", "status", "direction", "ASC"))));
        long report = publishedReport(body);
        try (XSSFWorkbook book = xlsx(post(admin, "/api/reports/" + report + "/export.xlsx",
                Map.of("filters", List.of(Map.of("field", "order_date", "operator", "BETWEEN",
                        "values", List.of("2024-01-01", "2024-12-31"))))))) {
            List<List<String>> rows = cells(book.getSheetAt(1));
            assertThat(rows).hasSize(4);
            assertThat(rows.get(3).getFirst()).startsWith("Only the first 2 rows are included");
            assertThat(cells(book.getSheet("About"))).anySatisfy(r -> assertThat(r)
                    .containsExactly("Filter", "order_date between 2024-01-01 and 2024-12-31"));
        }
    }
}
