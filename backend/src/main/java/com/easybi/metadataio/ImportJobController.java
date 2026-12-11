package com.easybi.metadataio;

import com.easybi.common.ApiException;
import com.easybi.common.PageResult;
import com.easybi.identity.AppUser;
import com.easybi.identity.Role;
import com.easybi.metadataio.ImportApi.Artifact;
import com.easybi.metadataio.ImportApi.ImportJob;
import com.easybi.metadataio.ImportApi.ImportJobSummary;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The import history, newest first. Platform administrators see every job; others only their own. The detail
 * holds the stored plan (one row per file row).
 */
@RestController
@RequestMapping("/api/metadata/imports")
@PreAuthorize(MetadataRoles.STEWARDS)
public class ImportJobController {

    private final ImportJobRepository jobs;
    private final MetadataProperties properties;

    public ImportJobController(ImportJobRepository jobs, MetadataProperties properties) {
        this.jobs = jobs;
        this.properties = properties;
    }

    /** The import and export limits, so a client can check a file before sending it. */
    public record Limits(int maxImportMb, int maxImportRows, int maxExportRows) {
    }

    @GetMapping("/limits")
    public Limits limits() {
        return new Limits(properties.maxImportMb(), properties.maxImportRows(), properties.maxExportRows());
    }

    @GetMapping
    public PageResult<ImportJobSummary> list(@AuthenticationPrincipal AppUser user,
                                             @RequestParam(required = false) Artifact artifact,
                                             @RequestParam(defaultValue = "0") int page,
                                             @RequestParam(defaultValue = "20") int size) {
        PageResult.check(page, size);
        Long owner = user.hasRole(Role.PLATFORM_ADMIN) ? null : user.id();
        return new PageResult<>(jobs.list(owner, artifact, page, size), page, size, jobs.count(owner, artifact));
    }

    @GetMapping("/{id}")
    public ImportJob get(@AuthenticationPrincipal AppUser user, @PathVariable long id) {
        ImportJob job = jobs.find(id).orElseThrow(ImportJobController::notFound);
        if (!user.hasRole(Role.PLATFORM_ADMIN) && jobs.owner(id).orElse(-1L) != user.id()) {
            throw notFound();
        }
        return job;
    }

    private static ApiException notFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "Import not found");
    }
}
