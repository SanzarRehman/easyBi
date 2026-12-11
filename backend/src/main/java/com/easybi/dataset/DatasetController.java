package com.easybi.dataset;

import com.easybi.dataset.DatasetApi.DatasetDetail;
import com.easybi.dataset.DatasetApi.DatasetRequest;
import com.easybi.dataset.DatasetApi.DatasetSummary;
import com.easybi.dataset.DatasetApi.PublishRequest;
import com.easybi.dataset.DatasetApi.Suggestions;
import com.easybi.dataset.DatasetApi.Validation;
import com.easybi.dataset.DatasetModel.Status;
import com.easybi.identity.AppUser;
import com.easybi.library.LibraryApi.ItemType;
import com.easybi.library.LibraryService;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Datasets (SEM-04..07, DS-01..12). Reading follows workspace membership; building needs a role that may read the
 * catalog and contributor rights in the workspace; publishing and deleting need workspace administrator rights.
 */
@RestController
@RequestMapping("/api/datasets")
public class DatasetController {

    static final String CATALOG_READERS = "hasAnyRole('PLATFORM_ADMIN', 'DATA_ADMIN', 'DATA_STEWARD', 'BI_DEVELOPER', "
            + "'ANALYST', 'AUDITOR')";

    private final DatasetService datasets;
    private final DatasetSuggestionService suggestions;
    private final LibraryService library;

    public DatasetController(DatasetService datasets, DatasetSuggestionService suggestions, LibraryService library) {
        this.datasets = datasets;
        this.suggestions = suggestions;
        this.library = library;
    }

    @GetMapping
    public List<DatasetSummary> list(@AuthenticationPrincipal AppUser user,
                                     @RequestParam(required = false) Long workspaceId,
                                     @RequestParam(required = false) String q) {
        return datasets.list(user, workspaceId, q);
    }

    @GetMapping("/{id}")
    public DatasetDetail get(@AuthenticationPrincipal AppUser user, @PathVariable long id) {
        DatasetDetail detail = datasets.detail(user, id);
        library.recordView(user, ItemType.DATASET, id);
        return detail;
    }

    /** Joinable tables (foreign keys, both directions) and proposed fields for a base table. */
    @GetMapping("/suggest")
    @PreAuthorize(CATALOG_READERS)
    public Suggestions suggest(@RequestParam long tableId) {
        return suggestions.suggest(tableId);
    }

    /** Checks a dataset definition without saving it; errors come back as 400 with the reason. */
    @PostMapping("/validate")
    @PreAuthorize(CATALOG_READERS)
    public Validation validate(@AuthenticationPrincipal AppUser user, @RequestBody DatasetRequest body) {
        return datasets.validate(user, body);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize(CATALOG_READERS)
    public Map<String, Long> create(@AuthenticationPrincipal AppUser user, @RequestBody DatasetRequest body) {
        return Map.of("id", datasets.create(user, body));
    }

    @PutMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize(CATALOG_READERS)
    public void update(@AuthenticationPrincipal AppUser user, @PathVariable long id,
                       @RequestBody DatasetRequest body) {
        datasets.update(user, id, body);
    }

    /** 409 with {@code unverifiedJoins} when a join is not verified and the body does not acknowledge it. */
    @PostMapping("/{id}/publish")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void publish(@AuthenticationPrincipal AppUser user, @PathVariable long id,
                        @RequestBody(required = false) PublishRequest body) {
        datasets.setStatus(user, id, Status.PUBLISHED,
                body != null && Boolean.TRUE.equals(body.acknowledgeUnverifiedJoins()));
    }

    @PostMapping("/{id}/unpublish")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void unpublish(@AuthenticationPrincipal AppUser user, @PathVariable long id) {
        datasets.setStatus(user, id, Status.DRAFT);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@AuthenticationPrincipal AppUser user, @PathVariable long id) {
        datasets.delete(user, id);
    }
}
