package com.easybi.ai.describe;

import com.easybi.ai.describe.DescriptionApi.DescriptionView;
import com.easybi.ai.describe.DescriptionApi.JobRequest;
import com.easybi.ai.describe.DescriptionApi.JobView;
import com.easybi.ai.describe.DescriptionApi.ReviewRequest;
import com.easybi.catalog.CatalogViews.Page;
import com.easybi.catalog.CatalogViews.TableSummary;
import com.easybi.identity.AppUser;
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

/** AI descriptions of catalog tables and columns; for platform and data administrators. */
@RestController
@RequestMapping("/api/ai/descriptions")
@PreAuthorize("hasAnyRole('PLATFORM_ADMIN', 'DATA_ADMIN')")
public class DescriptionController {

    private final DescriptionService descriptions;
    private final DescriptionJobService jobs;

    public DescriptionController(DescriptionService descriptions, DescriptionJobService jobs) {
        this.descriptions = descriptions;
        this.jobs = jobs;
    }

    @GetMapping("/tables/{tableId}")
    public DescriptionView get(@PathVariable long tableId) {
        return descriptions.view(tableId);
    }

    /** Generates (or regenerates) the suggestion for one table and waits for it. */
    @PostMapping("/tables/{tableId}/generate")
    public DescriptionView generate(@AuthenticationPrincipal AppUser user, @PathVariable long tableId) {
        return descriptions.generate(user, tableId);
    }

    @PostMapping("/tables/{tableId}/review")
    public DescriptionView review(@AuthenticationPrincipal AppUser user, @PathVariable long tableId,
                                  @RequestBody ReviewRequest body) {
        return descriptions.review(user, tableId, body);
    }

    /** Tables by AI description status (default SUGGESTED: the review queue). */
    @GetMapping("/tables")
    public Page<TableSummary> queue(@RequestParam(required = false) String status,
                                    @RequestParam(required = false) Long schemaId,
                                    @RequestParam(defaultValue = "0") int page,
                                    @RequestParam(defaultValue = "50") int size) {
        return descriptions.queue(status, schemaId, page, size);
    }

    @PostMapping("/jobs")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Map<String, Long> startJob(@AuthenticationPrincipal AppUser user, @RequestBody(required = false)
                                      JobRequest body) {
        JobRequest request = body == null ? new JobRequest(null, null) : body;
        return Map.of("id", jobs.start(user, request.schemaId(), request.onlyWithoutComment()));
    }

    @GetMapping("/jobs")
    public List<JobView> jobs(@RequestParam(defaultValue = "20") int limit) {
        return jobs.list(limit);
    }

    @GetMapping("/jobs/{id}")
    public JobView job(@PathVariable long id) {
        return jobs.get(id);
    }

    @PostMapping("/jobs/{id}/cancel")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void cancel(@AuthenticationPrincipal AppUser user, @PathVariable long id) {
        jobs.cancel(user, id);
    }
}
