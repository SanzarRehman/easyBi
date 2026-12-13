package com.easybi.export;

import com.easybi.audit.AuditService;
import com.easybi.common.AppClock;
import com.easybi.dashboard.DashboardApi;
import com.easybi.dataset.DatasetModel.DataKind;
import com.easybi.export.ExportApi.DashboardExportRequest;
import com.easybi.export.ExportService.Channel;
import com.easybi.export.ExportService.Export;
import com.easybi.identity.AppUser;
import com.easybi.identity.Role;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ExportServiceTest {

    private final SnapshotService snapshots = mock(SnapshotService.class);
    private final AuditService audit = mock(AuditService.class);
    private final AppClock clock = new AppClock(Clock.fixed(Instant.parse("2024-03-10T09:30:00Z"), ZoneOffset.UTC),
            "UTC");
    private final AppUser ana = new AppUser(7, "ana", "Ana Lima", "", true, Set.of(Role.ANALYST));

    private static Snapshot.Tile tile(String id, String title, boolean truncated) {
        List<List<Object>> rows = new ArrayList<>();
        rows.add(new ArrayList<>(List.of("North", new BigDecimal("90.00"))));
        rows.add(new ArrayList<>(List.of("South", new BigDecimal("60.00"))));
        return new Snapshot.Tile(id, title, null, XlsxTestSupport.result(List.of(
                XlsxTestSupport.dimension("region", "Region", DataKind.TEXT),
                XlsxTestSupport.measure("total__sum", "Total")), rows, truncated, List.of("Fan-out warning")),
                null, null);
    }

    @Test
    void aDashboardBecomesAnAboutSheetAndOneSheetPerReportTile() throws Exception {
        ExportService service = new ExportService(snapshots, audit, clock, 100_000);
        Snapshot snapshot = new Snapshot(Snapshot.Kind.DASHBOARD, 5, "Sales: overview", 3,
                List.of("Region is North", "Selection on Revenue: status = OPEN"),
                List.of(tile("a", "Revenue", false), new Snapshot.Tile("t", "Notes", null, null, null, "# Hi"),
                        tile("b", "Revenue", true),
                        new Snapshot.Tile("c", "About", null, null, "This report is not available to you", null)));
        when(snapshots.dashboard(eq(ana), eq(5L), any(), eq("a"), eq(100_000))).thenReturn(snapshot);

        Export export = service.dashboard(ana, 5, new DashboardExportRequest(null, null, null, null, " a "),
                Channel.DOWNLOAD);

        assertThat(export.fileName()).isEqualTo("sales-overview.xlsx");
        assertThat(export.rows()).isEqualTo(4);
        assertThat(export.truncated()).isTrue();
        try (XSSFWorkbook book = XlsxTestSupport.read(export.bytes())) {
            assertThat(book.getNumberOfSheets()).isEqualTo(4);
            assertThat(book.getSheetName(0)).isEqualTo("About");
            assertThat(book.getSheetName(1)).isEqualTo("Revenue");
            assertThat(book.getSheetName(2)).isEqualTo("Revenue (2)");
            assertThat(book.getSheetName(3)).isEqualTo("About (2)");
            XSSFSheet about = book.getSheet("About");
            List<String> lines = new ArrayList<>();
            about.forEach(r -> lines.add(r.getCell(0).getStringCellValue() + "=" + r.getCell(1).getStringCellValue()));
            assertThat(lines).contains("Dashboard=Sales: overview", "Version=3", "Exported at=2024-03-10 09:30 UTC",
                    "Exported by=Ana Lima (ana)", "Filter=Region is North",
                    "Filter=Selection on Revenue: status = OPEN", "Sheet “Revenue”=2 rows",
                    "Sheet “Revenue (2)”=2 rows (capped; more rows exist)",
                    "Sheet “About (2)”=Not exported: This report is not available to you");
            XSSFSheet capped = book.getSheet("Revenue (2)");
            assertThat(capped.getRow(4).getCell(0).getStringCellValue()).startsWith("Only the first 2 rows");
            assertThat(capped.getRow(5).getCell(0).getStringCellValue()).isEqualTo("Fan-out warning");
            assertThat(book.getSheet("About (2)").getRow(0).getCell(0).getStringCellValue())
                    .contains("not available to you");
        }
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> details = ArgumentCaptor.forClass(Map.class);
        verify(audit).record(eq("ana"), eq("DASHBOARD_EXPORTED"), eq("DASHBOARD"), eq(5L), details.capture());
        assertThat(details.getValue()).containsEntry("format", "XLSX").containsEntry("channel", "DOWNLOAD")
                .containsEntry("tiles", 3L).containsEntry("tileId", " a ").containsEntry("truncated", true);
    }

    @Test
    void aReportExportUsesTheRowCapAndIsAudited() throws Exception {
        ExportService service = new ExportService(snapshots, audit, clock, 5_000_000);
        assertThat(service.maxRows()).as("Excel's own limit").isEqualTo(ExportService.EXCEL_MAX_ROWS);
        when(snapshots.report(eq(ana), eq(9L), any(), anyInt())).thenReturn(new Snapshot(Snapshot.Kind.REPORT, 9,
                "Revenue", 1, List.of(), List.of(tile("report", "Revenue", false))));
        Export export = service.report(ana, 9, null, Channel.SUBSCRIPTION);
        verify(snapshots).report(ana, 9L, null, ExportService.EXCEL_MAX_ROWS);
        try (XSSFWorkbook book = XlsxTestSupport.read(export.bytes())) {
            assertThat(book.getSheet("About").getRow(5).getCell(1).getStringCellValue()).isEqualTo("None");
            assertThat(book.getSheet("Revenue").getRow(1).getCell(1).getNumericCellValue()).isEqualTo(90);
        }
        verify(audit).record(eq("ana"), eq("REPORT_EXPORTED"), eq("REPORT"), eq(9L), any(Map.class));
    }

    @Test
    void anExportWithoutRequestUsesTheSavedView() {
        ExportService service = new ExportService(snapshots, audit, clock, 0);
        assertThat(service.maxRows()).isEqualTo(1);
        when(snapshots.dashboard(eq(ana), eq(5L), any(DashboardApi.RunRequest.class), eq(null), eq(1)))
                .thenReturn(new Snapshot(Snapshot.Kind.DASHBOARD, 5, "", 1, List.of(), List.of()));
        Export export = service.dashboard(ana, 5, null, Channel.DOWNLOAD);
        assertThat(export.fileName()).isEqualTo("export.xlsx");
        assertThat(export.rows()).isZero();
    }

    @Test
    void fileNamesAreSlugs() {
        assertThat(ExportService.fileName("Ventes à l'été 2024")).isEqualTo("ventes-à-l-été-2024.xlsx");
        assertThat(ExportService.fileName(null)).isEqualTo("export.xlsx");
        assertThat(ExportService.fileName("a".repeat(100))).hasSize(85);
    }
}
