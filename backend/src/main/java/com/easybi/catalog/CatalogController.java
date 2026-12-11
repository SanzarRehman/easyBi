package com.easybi.catalog;

import com.easybi.access.DataPreviewService;
import com.easybi.catalog.CatalogViews.Overview;
import com.easybi.catalog.CatalogViews.Page;
import com.easybi.catalog.CatalogViews.ScanChangeView;
import com.easybi.catalog.CatalogViews.ScanJobView;
import com.easybi.catalog.CatalogViews.SchemaView;
import com.easybi.catalog.CatalogViews.SearchResult;
import com.easybi.catalog.CatalogViews.TableDetail;
import com.easybi.catalog.CatalogViews.TableSummary;
import com.easybi.catalog.scan.ScanService;
import com.easybi.catalog.scan.ScanService.ScanType;
import com.easybi.common.ApiException;
import com.easybi.identity.AppUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Metadata catalog API. Reading is open to every role that works with data (viewers only see published
 * content, not the physical catalog); starting scans is for platform and data administrators.
 */
@RestController
@RequestMapping("/api/catalog")
@PreAuthorize(CatalogController.CATALOG_READERS)
public class CatalogController {

    static final String CATALOG_READERS = "hasAnyRole('PLATFORM_ADMIN', 'DATA_ADMIN', 'DATA_STEWARD', 'BI_DEVELOPER', "
            + "'ANALYST', 'AUDITOR')";
    static final String SCAN_OPERATORS = "hasAnyRole('PLATFORM_ADMIN', 'DATA_ADMIN')";

    private final CatalogQueryService catalog;
    private final ScanService scans;
    private final DataPreviewService preview;
    private final com.easybi.connection.ConnectionRepository connections;

    public CatalogController(CatalogQueryService catalog, ScanService scans, DataPreviewService preview,
                             com.easybi.connection.ConnectionRepository connections) {
        this.catalog = catalog;
        this.scans = scans;
        this.preview = preview;
        this.connections = connections;
    }

    /** {@code connectionId}: the connection to scan; null scans the source configured on the server. */
    public record ScanRequest(@NotNull ScanType type, Long connectionId) {
    }

    @GetMapping("/overview")
    public Overview overview(@RequestParam(required = false) Long connectionId) {
        return catalog.overview(connectionId);
    }

    @GetMapping("/schemas")
    public List<SchemaView> schemas(@RequestParam(required = false) Long connectionId) {
        return catalog.schemas(connectionId);
    }

    @GetMapping("/schemas/{schemaId}/tables")
    public Page<TableSummary> tables(@PathVariable long schemaId, @RequestParam(required = false) String filter,
                                     @RequestParam(defaultValue = "0") int page,
                                     @RequestParam(defaultValue = "100") int size) {
        return catalog.tables(schemaId, filter, page, size);
    }

    @GetMapping("/tables/{tableId}")
    public TableDetail table(@PathVariable long tableId) {
        return catalog.table(tableId).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Table not found"));
    }

    /** Sample rows of a table, with the caller's row and column policies applied (DS-03). */
    @GetMapping("/tables/{tableId}/preview")
    public DataPreviewService.Preview preview(@AuthenticationPrincipal AppUser user, @PathVariable long tableId,
                                              @RequestParam(defaultValue = "50") int rows) {
        return preview.preview(user, tableId, rows);
    }

    @GetMapping("/search")
    public SearchResult search(@RequestParam("q") String query, @RequestParam(defaultValue = "30") int limit,
                               @RequestParam(required = false) Long connectionId) {
        if (query.length() > 200) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Search text is too long");
        }
        return catalog.search(query, limit, connectionId);
    }

    @GetMapping("/scans")
    public List<ScanJobView> scanJobs(@RequestParam(defaultValue = "20") int limit,
                                      @RequestParam(required = false) Long connectionId) {
        return catalog.scanJobs(limit, connectionId);
    }

    @GetMapping("/scans/{id}")
    public ScanJobView scanJob(@PathVariable long id) {
        return catalog.scanJob(id).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Scan not found"));
    }

    @GetMapping("/scans/{id}/changes")
    public List<ScanChangeView> scanChanges(@PathVariable long id, @RequestParam(defaultValue = "500") int limit) {
        return catalog.scanChanges(id, limit);
    }

    @PostMapping("/scans")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @PreAuthorize(SCAN_OPERATORS)
    public Map<String, Long> startScan(@AuthenticationPrincipal AppUser user, @Valid @RequestBody ScanRequest body) {
        if (body.connectionId() == null) {
            return Map.of("id", scans.startScan(body.type(), user.username()));
        }
        String key = connections.find(body.connectionId()).map(com.easybi.connection.DataConnection::key)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Connection not found"));
        return Map.of("id", scans.startScan(key, body.type(), user.username()));
    }
}
