package com.easybi.export;

import com.easybi.export.ExportApi.DashboardExportRequest;
import com.easybi.export.ExportService.Channel;
import com.easybi.export.ExportService.Export;
import com.easybi.identity.AppUser;
import com.easybi.report.ReportApi;
import java.nio.charset.StandardCharsets;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * Excel downloads of a report result or a dashboard, for anyone who may run them (same permissions and security as
 * running). POST, because the body carries the filters, selections and drills of the current view.
 */
@RestController
public class ExportController {

    static final MediaType XLSX = MediaType.parseMediaType(
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");

    private final ExportService exports;

    public ExportController(ExportService exports) {
        this.exports = exports;
    }

    @PostMapping("/api/reports/{id}/export.xlsx")
    public ResponseEntity<byte[]> report(@AuthenticationPrincipal AppUser user, @PathVariable long id,
                                         @RequestBody(required = false) ReportApi.RunRequest body) {
        return download(exports.report(user, id, body, Channel.DOWNLOAD));
    }

    @PostMapping("/api/dashboards/{id}/export.xlsx")
    public ResponseEntity<byte[]> dashboard(@AuthenticationPrincipal AppUser user, @PathVariable long id,
                                            @RequestBody(required = false) DashboardExportRequest body) {
        return download(exports.dashboard(user, id, body, Channel.DOWNLOAD));
    }

    static ResponseEntity<byte[]> download(Export export) {
        return ResponseEntity.ok()
                .contentType(XLSX)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(export.fileName(), StandardCharsets.UTF_8).build().toString())
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(export.bytes());
    }
}
