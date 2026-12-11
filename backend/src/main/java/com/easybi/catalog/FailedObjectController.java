package com.easybi.catalog;

import com.easybi.catalog.scan.FailedObjects;
import com.easybi.catalog.scan.FailedObjects.FailedObject;
import com.easybi.catalog.scan.FailedObjects.Status;
import com.easybi.catalog.scan.ScanService;
import com.easybi.common.ApiException;
import com.easybi.connection.ConnectionRepository;
import com.easybi.connection.DataConnection;
import com.easybi.identity.AppUser;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Objects a scan could not read, and retrying only those (META-15). Reading is for catalog readers; a retry starts
 * a scan job, so it is for platform and data administrators.
 */
@RestController
@RequestMapping("/api/catalog/failed-objects")
@PreAuthorize(CatalogController.CATALOG_READERS)
public class FailedObjectController {

    private final FailedObjects failedObjects;
    private final ScanService scans;
    private final ConnectionRepository connections;

    public FailedObjectController(FailedObjects failedObjects, ScanService scans, ConnectionRepository connections) {
        this.failedObjects = failedObjects;
        this.scans = scans;
        this.connections = connections;
    }

    /** @param ids failed objects to retry; empty or null: every open failure of the connection */
    public record RetryRequest(Long connectionId, List<Long> ids) {
    }

    /** {@code status}: FAILED (default), RESOLVED or ALL. */
    @GetMapping
    public List<FailedObject> list(@RequestParam(required = false) Long connectionId,
                                   @RequestParam(defaultValue = "FAILED") String status) {
        Status wanted = switch (status.toUpperCase(java.util.Locale.ROOT)) {
            case "FAILED" -> Status.FAILED;
            case "RESOLVED" -> Status.RESOLVED;
            case "ALL" -> null;
            default -> throw new ApiException(HttpStatus.BAD_REQUEST, "status must be FAILED, RESOLVED or ALL");
        };
        return failedObjects.list(connectionId == null ? null : connection(connectionId).key(), wanted);
    }

    @PostMapping("/retry")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @PreAuthorize(CatalogController.SCAN_OPERATORS)
    public Map<String, Object> retry(@AuthenticationPrincipal AppUser user, @RequestBody RetryRequest body) {
        if (body == null || body.connectionId() == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Choose the connection (connectionId)");
        }
        String key = connection(body.connectionId()).key();
        List<FailedObject> open = failedObjects.list(key, Status.FAILED);
        if (body.ids() != null && !body.ids().isEmpty()) {
            Set<Long> wanted = new HashSet<>(body.ids());
            open = open.stream().filter(o -> wanted.contains(o.id())).toList();
            if (open.size() != wanted.size()) {
                throw new ApiException(HttpStatus.NOT_FOUND,
                        "Some of these objects are not open failures of the connection");
            }
        }
        long job = scans.startRetry(key, open, user.username());
        return Map.of("id", job, "objects", open.size());
    }

    private DataConnection connection(long id) {
        return connections.find(id).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Connection not found"));
    }
}
