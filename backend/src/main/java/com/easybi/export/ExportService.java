package com.easybi.export;

import com.easybi.audit.AuditService;
import com.easybi.common.AppClock;
import com.easybi.dashboard.DashboardApi;
import com.easybi.export.ExportApi.DashboardExportRequest;
import com.easybi.identity.AppUser;
import com.easybi.query.QueryResult;
import com.easybi.report.ReportApi;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Excel exports of a report's result or a whole dashboard (one sheet per report tile after an "About" sheet), made
 * from a {@link Snapshot}: exactly what the user sees, with their row policies, without hidden columns and with
 * masked values masked. Each report returns at most {@code easybi.export.max-rows} rows (the report's own row limit
 * still applies when it has one); a capped sheet says so. Every export is audited.
 */
@Service
public class ExportService {

    /** Excel's own limit is 1,048,576 rows per sheet, header included. */
    static final int EXCEL_MAX_ROWS = 1_000_000;
    private static final DateTimeFormatter AT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm z", Locale.ROOT);

    /** Where an export goes: downloaded in the app, or attached to a subscription email. */
    public enum Channel { DOWNLOAD, SUBSCRIPTION }

    /** A finished workbook and the file name to give it. */
    public record Export(String fileName, byte[] bytes, int rows, boolean truncated) {
    }

    private final SnapshotService snapshots;
    private final AuditService audit;
    private final AppClock clock;
    private final int maxRows;

    public ExportService(SnapshotService snapshots, AuditService audit, AppClock clock,
                         @Value("${easybi.export.max-rows:100000}") int maxRows) {
        this.snapshots = snapshots;
        this.audit = audit;
        this.clock = clock;
        this.maxRows = Math.clamp(maxRows, 1, EXCEL_MAX_ROWS);
    }

    public int maxRows() {
        return maxRows;
    }

    public Export report(AppUser user, long id, ReportApi.RunRequest request, Channel channel) {
        Snapshot snapshot = snapshots.report(user, id, request, maxRows);
        Export export = workbook(user, snapshot);
        Map<String, Object> details = details(channel, export);
        audit.record(user.username(), "REPORT_EXPORTED", "REPORT", id, details);
        return export;
    }

    public Export dashboard(AppUser user, long id, DashboardExportRequest request, Channel channel) {
        DashboardExportRequest r = request == null ? new DashboardExportRequest(null, null, null, null, null) : request;
        Snapshot snapshot = snapshots.dashboard(user, id, new DashboardApi.RunRequest(r.filters(), r.version(),
                r.crossFilters(), r.drills()), blank(r.tileId()), maxRows);
        Export export = workbook(user, snapshot);
        Map<String, Object> details = details(channel, export);
        details.put("tiles", snapshot.tiles().stream().filter(t -> !t.text()).count());
        if (blank(r.tileId()) != null) {
            details.put("tileId", r.tileId());
        }
        audit.record(user.username(), "DASHBOARD_EXPORTED", "DASHBOARD", id, details);
        return export;
    }

    /** The workbook of a snapshot: "About" first, then one sheet per report tile. */
    Export workbook(AppUser user, Snapshot snapshot) {
        SheetNames names = new SheetNames();
        String about = names.next("About");
        List<XlsxBook.Sheet> sheets = new ArrayList<>();
        List<List<Object>> pairs = new ArrayList<>();
        pairs.add(List.of(snapshot.kind() == Snapshot.Kind.REPORT ? "Report" : "Dashboard", snapshot.name()));
        pairs.add(List.of("Version", String.valueOf(snapshot.versionNo())));
        pairs.add(List.of("Exported at", clock.zonedNow().format(AT)));
        pairs.add(List.of("Exported by", user.displayName() == null || user.displayName().isBlank()
                ? user.username() : user.displayName() + " (" + user.username() + ")"));
        if (snapshot.filters().isEmpty()) {
            pairs.add(List.of("Filters", "None"));
        }
        snapshot.filters().forEach(f -> pairs.add(List.of("Filter", f)));
        pairs.add(List.of("Security", "Your row and column access applies: rows you may not see are left out, "
                + "hidden columns are not included and masked values stay masked."));
        int rows = 0;
        boolean truncated = false;
        List<XlsxBook.Sheet> data = new ArrayList<>();
        for (Snapshot.Tile tile : snapshot.tiles()) {
            if (tile.text()) {
                continue;
            }
            String name = names.next(tile.title());
            if (tile.result() == null) {
                String reason = tile.error() == null ? "No data." : tile.error();
                data.add(new XlsxBook.Sheet(name, List.of(), List.of(), List.of("This visual could not be exported: "
                        + reason)));
                pairs.add(List.of("Sheet “" + name + "”", "Not exported: " + reason));
                continue;
            }
            QueryResult result = tile.result();
            List<String> notes = new ArrayList<>();
            if (result.truncated()) {
                notes.add("Only the first " + String.format(Locale.ROOT, "%,d", result.rowCount())
                        + " rows are included; more rows exist. Add filters to export the rest.");
                truncated = true;
            }
            notes.addAll(result.warnings());
            rows += result.rowCount();
            data.add(XlsxBook.Sheet.of(name, result, notes));
            pairs.add(List.of("Sheet “" + name + "”", String.format(Locale.ROOT, "%,d", result.rowCount()) + " rows"
                    + (result.truncated() ? " (capped; more rows exist)" : "")));
        }
        sheets.add(XlsxBook.Sheet.pairs(about, pairs));
        sheets.addAll(data);
        byte[] bytes = XlsxWriter.write(new XlsxBook(sheets));
        return new Export(fileName(snapshot.name()), bytes, rows, truncated);
    }

    private static Map<String, Object> details(Channel channel, Export export) {
        Map<String, Object> details = new HashMap<>();
        details.put("format", "XLSX");
        details.put("channel", channel.name());
        details.put("rows", export.rows());
        details.put("truncated", export.truncated());
        return details;
    }

    /** "Sales by region" → "sales-by-region.xlsx". */
    static String fileName(String name) {
        String slug = name == null ? "" : name.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", "-")
                .replaceAll("(^-+)|(-+$)", "");
        if (slug.length() > 80) {
            slug = slug.substring(0, 80).replaceAll("-+$", "");
        }
        return (slug.isEmpty() ? "export" : slug) + ".xlsx";
    }

    private static String blank(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
