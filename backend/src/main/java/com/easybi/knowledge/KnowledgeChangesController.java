package com.easybi.knowledge;

import com.easybi.identity.AppUser;
import com.easybi.knowledge.KnowledgePrepare.ChangeView;
import com.easybi.knowledge.KnowledgePrepare.PrepareRequest;
import com.easybi.knowledge.KnowledgePrepare.PrepareResult;
import java.util.List;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** What changed in the source since the knowledge was prepared, and preparing a schema (/api/knowledge). */
@RestController
@RequestMapping("/api/knowledge")
@PreAuthorize(KnowledgeController.STEWARDS)
public class KnowledgeChangesController {

    private final KnowledgePrepare prepare;

    public KnowledgeChangesController(KnowledgePrepare prepare) {
        this.prepare = prepare;
    }

    @GetMapping("/changes")
    public List<ChangeView> changes(@RequestParam(required = false) Long schemaId,
                                    @RequestParam(required = false) String status,
                                    @RequestParam(defaultValue = "50") int limit) {
        return prepare.changes(schemaId, status == null || status.isBlank() ? null : status, limit);
    }

    @PostMapping("/changes/{id}/handled")
    public ChangeView handled(@AuthenticationPrincipal AppUser user, @PathVariable long id) {
        return prepare.handled(user, id);
    }

    @PostMapping("/schemas/{schemaId}/prepare")
    @PreAuthorize(KnowledgeController.ADMINS)
    public PrepareResult prepare(@AuthenticationPrincipal AppUser user, @PathVariable long schemaId,
                                 @RequestBody(required = false) PrepareRequest body) {
        return prepare.prepare(user, schemaId, body);
    }
}
