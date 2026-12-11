package com.easybi.ai.embedding;

import com.easybi.ai.embedding.EmbeddingApi.JobView;
import com.easybi.ai.embedding.EmbeddingApi.RebuildRequest;
import com.easybi.ai.embedding.EmbeddingApi.Status;
import com.easybi.identity.AppUser;
import java.util.List;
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

/** Embeddings for hybrid retrieval: status and background rebuilds; for platform and data administrators. */
@RestController
@RequestMapping("/api/ai/embeddings")
@PreAuthorize("hasAnyRole('PLATFORM_ADMIN', 'DATA_ADMIN')")
public class EmbeddingController {

    private final EmbeddingService embeddings;
    private final EmbeddingJobService jobs;

    public EmbeddingController(EmbeddingService embeddings, EmbeddingJobService jobs) {
        this.embeddings = embeddings;
        this.jobs = jobs;
    }

    @GetMapping("/status")
    public Status status() {
        return embeddings.status();
    }

    /** Starts a background job that embeds what is new or changed ({@code full}: everything). */
    @PostMapping("/rebuild")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public JobView rebuild(@AuthenticationPrincipal AppUser user, @RequestBody(required = false) RebuildRequest body) {
        return jobs.start(user, body != null && Boolean.TRUE.equals(body.full()));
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
    public JobView cancel(@AuthenticationPrincipal AppUser user, @PathVariable long id) {
        return jobs.cancel(user, id);
    }
}
