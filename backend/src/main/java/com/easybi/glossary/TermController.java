package com.easybi.glossary;

import com.easybi.common.PageResult;
import com.easybi.glossary.GlossaryApi.AiDraft;
import com.easybi.glossary.GlossaryApi.DeprecateRequest;
import com.easybi.glossary.GlossaryApi.MappingRequest;
import com.easybi.glossary.GlossaryApi.SynonymRequest;
import com.easybi.glossary.GlossaryApi.TargetType;
import com.easybi.glossary.GlossaryApi.TermRequest;
import com.easybi.glossary.GlossaryApi.TermStatus;
import com.easybi.glossary.GlossaryApi.TermSummary;
import com.easybi.glossary.GlossaryApi.TermView;
import com.easybi.glossary.GlossaryApi.VersionView;
import com.easybi.glossary.GlossaryApi.WorkflowRequest;
import com.easybi.identity.AppUser;
import java.util.List;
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
 * Glossary terms (SEM-02, SEM-03, SEM-12..14): every catalog reader reads them; data stewards, data administrators
 * and platform administrators write, review and approve. AI may draft a definition but never changes a status.
 */
@RestController
@RequestMapping("/api/glossary/terms")
@PreAuthorize(GlossaryRoles.READERS)
public class TermController {

    private final TermService terms;
    private final TermReviewService review;
    private final MappingService mappings;
    private final GlossaryDraftService drafts;

    public TermController(TermService terms, TermReviewService review, MappingService mappings,
                          GlossaryDraftService drafts) {
        this.terms = terms;
        this.review = review;
        this.mappings = mappings;
        this.drafts = drafts;
    }

    @GetMapping
    public PageResult<TermSummary> list(@RequestParam(required = false) TermStatus status,
                                        @RequestParam(required = false) Long domainId,
                                        @RequestParam(required = false) String q,
                                        @RequestParam(required = false) TargetType mappedType,
                                        @RequestParam(required = false) Long mappedId,
                                        @RequestParam(required = false) String mappedField,
                                        @RequestParam(defaultValue = "0") int page,
                                        @RequestParam(defaultValue = "20") int size) {
        return terms.list(status, domainId, q, mappedType, mappedId, mappedField, page, size);
    }

    @GetMapping("/{id}")
    public TermView get(@AuthenticationPrincipal AppUser user, @PathVariable long id) {
        return terms.get(user, id);
    }

    @GetMapping("/{id}/versions")
    public List<VersionView> versions(@PathVariable long id) {
        return terms.versions(id);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize(GlossaryRoles.STEWARDS)
    public TermView create(@AuthenticationPrincipal AppUser user, @RequestBody TermRequest body) {
        return terms.create(user, body);
    }

    @PutMapping("/{id}")
    @PreAuthorize(GlossaryRoles.STEWARDS)
    public TermView update(@AuthenticationPrincipal AppUser user, @PathVariable long id,
                           @RequestBody TermRequest body) {
        return terms.update(user, id, body);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize(GlossaryRoles.STEWARDS)
    public void delete(@AuthenticationPrincipal AppUser user, @PathVariable long id) {
        terms.delete(user, id);
    }

    @DeleteMapping("/{id}/revision")
    @PreAuthorize(GlossaryRoles.STEWARDS)
    public TermView discardRevision(@AuthenticationPrincipal AppUser user, @PathVariable long id) {
        return terms.discardRevision(user, id);
    }

    // ---- workflow -----------------------------------------------------------------------------------------------

    @PostMapping("/{id}/submit")
    @PreAuthorize(GlossaryRoles.STEWARDS)
    public TermView submit(@AuthenticationPrincipal AppUser user, @PathVariable long id,
                           @RequestBody(required = false) WorkflowRequest body) {
        return review.submit(user, id, body);
    }

    @PostMapping("/{id}/approve")
    @PreAuthorize(GlossaryRoles.STEWARDS)
    public TermView approve(@AuthenticationPrincipal AppUser user, @PathVariable long id,
                            @RequestBody(required = false) WorkflowRequest body) {
        return review.approve(user, id, body);
    }

    @PostMapping("/{id}/reject")
    @PreAuthorize(GlossaryRoles.STEWARDS)
    public TermView reject(@AuthenticationPrincipal AppUser user, @PathVariable long id,
                           @RequestBody(required = false) WorkflowRequest body) {
        return review.reject(user, id, body);
    }

    @PostMapping("/{id}/deprecate")
    @PreAuthorize(GlossaryRoles.STEWARDS)
    public TermView deprecate(@AuthenticationPrincipal AppUser user, @PathVariable long id,
                              @RequestBody(required = false) DeprecateRequest body) {
        return review.deprecate(user, id, body);
    }

    @PostMapping("/{id}/restore")
    @PreAuthorize(GlossaryRoles.STEWARDS)
    public TermView restore(@AuthenticationPrincipal AppUser user, @PathVariable long id,
                            @RequestBody(required = false) WorkflowRequest body) {
        return review.restore(user, id, body);
    }

    // ---- synonyms and mappings ----------------------------------------------------------------------------------

    @PostMapping("/{id}/synonyms")
    @PreAuthorize(GlossaryRoles.STEWARDS)
    public TermView addSynonym(@AuthenticationPrincipal AppUser user, @PathVariable long id,
                               @RequestBody SynonymRequest body) {
        return terms.addSynonym(user, id, body);
    }

    @DeleteMapping("/{id}/synonyms/{synonymId}")
    @PreAuthorize(GlossaryRoles.STEWARDS)
    public TermView removeSynonym(@AuthenticationPrincipal AppUser user, @PathVariable long id,
                                  @PathVariable long synonymId) {
        return terms.removeSynonym(user, id, synonymId);
    }

    @PostMapping("/{id}/mappings")
    @PreAuthorize(GlossaryRoles.STEWARDS)
    public TermView addMapping(@AuthenticationPrincipal AppUser user, @PathVariable long id,
                               @RequestBody MappingRequest body) {
        return mappings.add(user, id, body);
    }

    @DeleteMapping("/{id}/mappings/{mappingId}")
    @PreAuthorize(GlossaryRoles.STEWARDS)
    public TermView removeMapping(@AuthenticationPrincipal AppUser user, @PathVariable long id,
                                  @PathVariable long mappingId) {
        return mappings.remove(user, id, mappingId);
    }

    // ---- AI -----------------------------------------------------------------------------------------------------

    /** A suggested definition and synonyms; nothing is saved. 503 when the AI assistant is off. */
    @PostMapping("/{id}/ai-draft")
    @PreAuthorize(GlossaryRoles.STEWARDS)
    public AiDraft aiDraft(@AuthenticationPrincipal AppUser user, @PathVariable long id) {
        return drafts.draft(user, id);
    }
}
