package com.easybi.glossary;

import com.easybi.common.ApiException;
import com.easybi.glossary.GlossaryApi.ChangeType;
import com.easybi.glossary.GlossaryApi.RevisionStatus;
import com.easybi.glossary.GlossaryApi.TermStatus;
import org.springframework.http.HttpStatus;

/**
 * The term state machine (SEM-13). A term moves DRAFT → IN_REVIEW → APPROVED → DEPRECATED; a rejection sends it
 * back to DRAFT and a restore brings a deprecated term back to APPROVED. An APPROVED term is never edited in place:
 * edits become a pending revision with its own DRAFT → IN_REVIEW review, and only its approval changes the live
 * text. Anything else is an illegal transition (409).
 */
final class TermWorkflow {

    enum Action { EDIT, SUBMIT, APPROVE, REJECT, DEPRECATE, RESTORE, DELETE, CHANGE_PARTS }

    /** Where a term is: its status and, for APPROVED terms, the state of a pending revision (or null). */
    record State(TermStatus status, RevisionStatus revision) {
    }

    /**
     * The state after an action. {@code applyRevision}: the pending revision becomes the live text;
     * {@code discardRevision}: the pending revision is dropped.
     */
    record Transition(TermStatus status, RevisionStatus revision, ChangeType change, boolean applyRevision,
                      boolean discardRevision) {
    }

    private TermWorkflow() {
    }

    static Transition apply(State state, Action action) {
        TermStatus status = state.status();
        RevisionStatus revision = state.revision();
        return switch (action) {
            case EDIT -> switch (status) {
                case DRAFT, IN_REVIEW -> to(status, null, ChangeType.UPDATED);
                case APPROVED -> to(status, RevisionStatus.DRAFT, ChangeType.REVISION_SAVED);
                case DEPRECATED -> throw conflict("A deprecated term cannot be edited; restore it first");
            };
            case SUBMIT -> {
                if (status == TermStatus.DRAFT) {
                    yield to(TermStatus.IN_REVIEW, null, ChangeType.SUBMITTED);
                }
                if (status == TermStatus.APPROVED && revision == RevisionStatus.DRAFT) {
                    yield to(status, RevisionStatus.IN_REVIEW, ChangeType.REVISION_SUBMITTED);
                }
                throw conflict("Only a draft term, or a draft revision of an approved term, can be submitted "
                        + "(the term is " + describe(state) + ")");
            }
            case APPROVE -> {
                if (status == TermStatus.IN_REVIEW) {
                    yield to(TermStatus.APPROVED, null, ChangeType.APPROVED);
                }
                if (status == TermStatus.APPROVED && revision == RevisionStatus.IN_REVIEW) {
                    yield new Transition(status, null, ChangeType.REVISION_APPROVED, true, false);
                }
                throw conflict("Only a term or revision in review can be approved (the term is " + describe(state)
                        + ")");
            }
            case REJECT -> {
                if (status == TermStatus.IN_REVIEW) {
                    yield to(TermStatus.DRAFT, null, ChangeType.REJECTED);
                }
                if (status == TermStatus.APPROVED && revision == RevisionStatus.IN_REVIEW) {
                    yield to(status, RevisionStatus.DRAFT, ChangeType.REVISION_REJECTED);
                }
                throw conflict("Only a term or revision in review can be rejected (the term is " + describe(state)
                        + ")");
            }
            case DEPRECATE -> {
                if (status == TermStatus.APPROVED) {
                    yield new Transition(TermStatus.DEPRECATED, null, ChangeType.DEPRECATED, false,
                            revision != null);
                }
                throw conflict("Only an approved term can be deprecated (the term is " + describe(state)
                        + "); delete a draft instead");
            }
            case RESTORE -> {
                if (status == TermStatus.DEPRECATED) {
                    yield to(TermStatus.APPROVED, null, ChangeType.RESTORED);
                }
                throw conflict("Only a deprecated term can be restored (the term is " + describe(state) + ")");
            }
            case DELETE -> {
                if (status == TermStatus.DRAFT) {
                    yield to(status, null, null);
                }
                throw conflict("Only a draft term can be deleted; deprecate it instead (the term is "
                        + describe(state) + ")");
            }
            case CHANGE_PARTS -> {
                if (status == TermStatus.DEPRECATED) {
                    throw conflict("A deprecated term keeps its synonyms and mappings; restore it to change them");
                }
                yield to(status, revision, null);
            }
        };
    }

    private static Transition to(TermStatus status, RevisionStatus revision, ChangeType change) {
        return new Transition(status, revision, change, false, false);
    }

    static String describe(State state) {
        String status = state.status().name();
        return state.revision() == null ? status
                : status + " with a revision in " + state.revision().name();
    }

    private static ApiException conflict(String message) {
        return new ApiException(HttpStatus.CONFLICT, message);
    }
}
