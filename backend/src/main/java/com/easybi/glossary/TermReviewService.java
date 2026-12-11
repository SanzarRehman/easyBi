package com.easybi.glossary;

import com.easybi.audit.AuditService;
import com.easybi.common.ApiException;
import com.easybi.glossary.GlossaryApi.DeprecateRequest;
import com.easybi.glossary.GlossaryApi.RevisionStatus;
import com.easybi.glossary.GlossaryApi.TermStatus;
import com.easybi.glossary.GlossaryApi.TermView;
import com.easybi.glossary.GlossaryApi.WorkflowRequest;
import com.easybi.glossary.TermRepository.TermRow;
import com.easybi.glossary.TermService.RevisionContent;
import com.easybi.glossary.TermWorkflow.Action;
import com.easybi.glossary.TermWorkflow.Transition;
import com.easybi.identity.AppUser;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The review workflow of terms (SEM-13, SEM-14): submit, approve, reject, deprecate and restore, for terms and for
 * pending revisions of approved terms. Each action locks the term, checks the transition (409 when illegal),
 * records a new version and an audit event.
 */
@Service
public class TermReviewService {

    private final TermService service;
    private final TermRepository terms;
    private final DomainRepository domains;
    private final TermHistory history;
    private final AuditService audit;
    private final boolean requireDifferentApprover;

    public TermReviewService(TermService service, TermRepository terms, DomainRepository domains,
                             TermHistory history, AuditService audit, GlossaryProperties properties) {
        this.service = service;
        this.terms = terms;
        this.domains = domains;
        this.history = history;
        this.audit = audit;
        this.requireDifferentApprover = properties.requireDifferentApprover();
    }

    @Transactional
    public TermView submit(AppUser user, long id, WorkflowRequest request) {
        TermRow row = service.lock(id);
        Transition t = TermWorkflow.apply(TermService.state(row), Action.SUBMIT);
        String comment = comment(request, false);
        if (t.revision() == RevisionStatus.IN_REVIEW) {
            terms.setRevisionStatus(id, RevisionStatus.IN_REVIEW);
        } else {
            terms.setStatus(id, t.status());
        }
        terms.markSubmitted(id, user.id());
        terms.setReviewComment(id, null);
        return finish(user, row, t, comment, Map.of());
    }

    @Transactional
    public TermView approve(AppUser user, long id, WorkflowRequest request) {
        TermRow row = service.lock(id);
        Transition t = TermWorkflow.apply(TermService.state(row), Action.APPROVE);
        String comment = comment(request, false);
        if (requireDifferentApprover && row.submittedById() != null && row.submittedById() == user.id()) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Someone other than the submitter must approve this");
        }
        if (t.applyRevision()) {
            applyRevision(row);
        } else {
            terms.setStatus(id, t.status());
        }
        terms.markApproved(id, user.id());
        terms.setReviewComment(id, null);
        return finish(user, row, t, comment, Map.of());
    }

    @Transactional
    public TermView reject(AppUser user, long id, WorkflowRequest request) {
        TermRow row = service.lock(id);
        Transition t = TermWorkflow.apply(TermService.state(row), Action.REJECT);
        String comment = comment(request, true);
        if (t.revision() == RevisionStatus.DRAFT) {
            terms.setRevisionStatus(id, RevisionStatus.DRAFT);
        } else {
            terms.setStatus(id, t.status());
        }
        terms.setReviewComment(id, comment);
        return finish(user, row, t, comment, Map.of());
    }

    /** Deprecates an approved term; it keeps its synonyms and mappings and may point at its replacement. */
    @Transactional
    public TermView deprecate(AppUser user, long id, DeprecateRequest request) {
        TermRow row = service.lock(id);
        Transition t = TermWorkflow.apply(TermService.state(row), Action.DEPRECATE);
        String comment = GlossaryText.optional(request == null ? null : request.comment(), "comment",
                GlossaryText.MAX_COMMENT);
        Long replacementId = request == null ? null : request.replacementTermId();
        Map<String, Object> more = new LinkedHashMap<>();
        if (replacementId != null) {
            if (replacementId == id) {
                throw GlossaryText.bad("A term cannot replace itself");
            }
            TermRow replacement = terms.find(replacementId)
                    .orElseThrow(() -> GlossaryText.bad("The replacement term does not exist"));
            if (replacement.status() != TermStatus.APPROVED) {
                throw new ApiException(HttpStatus.CONFLICT, "The replacement term must be approved");
            }
            more.put("replacement", replacement.key());
        }
        terms.setStatus(id, t.status());
        terms.setReplacement(id, replacementId);
        if (t.discardRevision()) {
            terms.clearRevision(id);
            more.put("revisionDiscarded", true);
        }
        terms.setReviewComment(id, comment);
        return finish(user, row, t, comment, more);
    }

    @Transactional
    public TermView restore(AppUser user, long id, WorkflowRequest request) {
        TermRow row = service.lock(id);
        Transition t = TermWorkflow.apply(TermService.state(row), Action.RESTORE);
        String comment = comment(request, false);
        service.requireFreeName(row.name(), id);
        terms.setStatus(id, t.status());
        terms.setReplacement(id, null);
        terms.setReviewComment(id, null);
        return finish(user, row, t, comment, Map.of());
    }

    /** Makes an approved revision the live text. */
    private void applyRevision(TermRow row) {
        RevisionContent content = service.revision(row);
        if (content.domainId() != null && domains.find(content.domainId()).isEmpty()) {
            throw new ApiException(HttpStatus.CONFLICT, "The revision's domain no longer exists; edit the revision");
        }
        if (content.ownerId() != null && !domains.userExists(content.ownerId())) {
            throw new ApiException(HttpStatus.CONFLICT, "The revision's owner no longer exists; edit the revision");
        }
        try {
            terms.updateContent(row.id(), content.name(), content.definition(), content.domainId(),
                    content.ownerId(), content.certified());
        } catch (DuplicateKeyException e) {
            throw TermService.nameTaken(content.name());
        }
        terms.clearRevision(row.id());
        terms.refreshSearchText(row.id());
    }

    private TermView finish(AppUser user, TermRow before, Transition t, String comment, Map<String, ?> more) {
        history.record(before.id(), t.change(), comment, user.id());
        Map<String, Object> details = TermService.details(before.key(), before.name(), more);
        details.put("from", TermWorkflow.describe(TermService.state(before)));
        details.put("to", t.revision() == null ? t.status().name() : t.status().name() + " with a revision in "
                + t.revision().name());
        if (comment != null) {
            details.put("comment", comment.length() > 200 ? comment.substring(0, 200) + "…" : comment);
        }
        audit.record(user.username(), "GLOSSARY_TERM_" + t.change().name(), "GLOSSARY_TERM", before.id(), details);
        return service.get(user, before.id());
    }

    private static String comment(WorkflowRequest request, boolean required) {
        String comment = request == null ? null : request.comment();
        return required ? GlossaryText.required(comment, "comment", GlossaryText.MAX_COMMENT)
                : GlossaryText.optional(comment, "comment", GlossaryText.MAX_COMMENT);
    }
}
