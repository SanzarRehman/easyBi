package com.easybi.query;

import com.easybi.identity.AppUser;
import com.easybi.query.QueryHistoryService.Entry;
import com.easybi.query.QueryService.DistinctValues;
import java.util.List;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Governed data queries against datasets. Open to every signed-in user: workspace membership decides which datasets
 * they can query, and their row and column policies decide what comes back.
 */
@RestController
public class QueryController {

    private final QueryService queries;
    private final QueryHistoryService history;

    public QueryController(QueryService queries, QueryHistoryService history) {
        this.queries = queries;
        this.history = history;
    }

    /** Runs a report query definition (see {@link QueryDefinition}). */
    @PostMapping("/api/query")
    public QueryResult run(@AuthenticationPrincipal AppUser user, @RequestBody QueryDefinition definition) {
        return queries.run(user, definition);
    }

    /**
     * Checks a definition for the caller without running it: the result columns, or a 400/403 problem whose
     * {@code errors} give a code, path and (in formulas) position for every problem.
     */
    @PostMapping("/api/query/validate")
    public QueryService.QueryCheck validate(@AuthenticationPrincipal AppUser user,
                                            @RequestBody QueryDefinition definition) {
        return queries.check(user, definition);
    }

    /** The SQL and parameters a definition compiles to for the caller. Developers and administrators only. */
    @PostMapping("/api/query/explain")
    public QueryService.Explanation explain(@AuthenticationPrincipal AppUser user,
                                            @RequestBody QueryDefinition definition) {
        return queries.explain(user, definition);
    }

    /** The caller's own recent queries. */
    @GetMapping("/api/query/history")
    public List<Entry> history(@AuthenticationPrincipal AppUser user, @RequestParam(required = false) Long datasetId,
                               @RequestParam(defaultValue = "50") int limit) {
        return history.forUser(user, datasetId, limit);
    }

    /** Distinct values of one field for filter dropdowns, searchable by prefix (case-insensitive). */
    @GetMapping("/api/datasets/{id}/fields/{field}/values")
    public DistinctValues values(@AuthenticationPrincipal AppUser user, @PathVariable long id,
                                 @PathVariable String field, @RequestParam(required = false) String prefix,
                                 @RequestParam(defaultValue = "100") int limit) {
        return queries.distinctValues(user, id, field, prefix, limit);
    }
}
