package com.easybi.graph.relationship;

import com.easybi.common.ApiException;
import com.easybi.common.PageResult;
import com.easybi.connection.ConnectionRepository;
import com.easybi.connection.DataConnection;
import com.easybi.graph.relationship.RelationshipModel.Method;
import com.easybi.graph.relationship.RelationshipModel.Relationship;
import com.easybi.graph.relationship.RelationshipModel.State;
import com.easybi.graph.relationship.RelationshipRepository.Filter;
import com.easybi.graph.relationship.RelationshipService.CreateRequest;
import com.easybi.graph.relationship.RelationshipService.EditRequest;
import com.easybi.graph.relationship.RelationshipService.ReviewRequest;
import com.easybi.identity.AppUser;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * The relationship registry (KG-03, KG-08). Catalog readers may list relationships; reviewing, defining and deleting
 * them is for data stewards, data administrators and platform administrators.
 */
@RestController
@RequestMapping("/api/relationships")
@PreAuthorize(RelationshipController.CATALOG_READERS)
public class RelationshipController {

    public static final String CATALOG_READERS = "hasAnyRole('PLATFORM_ADMIN', 'DATA_ADMIN', 'DATA_STEWARD', "
            + "'BI_DEVELOPER', 'ANALYST', 'AUDITOR')";
    public static final String REVIEWERS = "hasAnyRole('PLATFORM_ADMIN', 'DATA_ADMIN', 'DATA_STEWARD')";

    private final RelationshipService relationships;
    private final ConnectionRepository connections;

    public RelationshipController(RelationshipService relationships, ConnectionRepository connections) {
        this.relationships = relationships;
        this.connections = connections;
    }

    @GetMapping
    public PageResult<Relationship> list(@RequestParam(required = false) State state,
                                         @RequestParam(required = false) Method method,
                                         @RequestParam(required = false) Long tableId,
                                         @RequestParam(required = false) Long schemaId,
                                         @RequestParam(required = false) Long connectionId,
                                         @RequestParam(required = false) Double minConfidence,
                                         @RequestParam(defaultValue = "false") boolean includeRemoved,
                                         @RequestParam(defaultValue = "0") int page,
                                         @RequestParam(defaultValue = "50") int size) {
        String key = connectionId == null ? null : connections.find(connectionId).map(DataConnection::key)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Connection not found"));
        return relationships.list(new Filter(state, method, tableId, schemaId, key, minConfidence, includeRemoved),
                page, size);
    }

    @GetMapping("/{id}")
    public Relationship get(@PathVariable long id) {
        return relationships.get(id);
    }

    @PostMapping("/{id}/approve")
    @PreAuthorize(REVIEWERS)
    public Relationship approve(@AuthenticationPrincipal AppUser user, @PathVariable long id,
                                @RequestBody(required = false) ReviewRequest body) {
        return relationships.approve(user, id, body);
    }

    @PostMapping("/{id}/reject")
    @PreAuthorize(REVIEWERS)
    public Relationship reject(@AuthenticationPrincipal AppUser user, @PathVariable long id,
                               @RequestBody(required = false) ReviewRequest body) {
        return relationships.reject(user, id, body);
    }

    @PatchMapping("/{id}")
    @PreAuthorize(REVIEWERS)
    public Relationship edit(@AuthenticationPrincipal AppUser user, @PathVariable long id,
                             @RequestBody EditRequest body) {
        return relationships.edit(user, id, body);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize(REVIEWERS)
    public Relationship create(@AuthenticationPrincipal AppUser user, @RequestBody CreateRequest body) {
        return relationships.create(user, body);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize(REVIEWERS)
    public void delete(@AuthenticationPrincipal AppUser user, @PathVariable long id) {
        relationships.delete(user, id);
    }
}
