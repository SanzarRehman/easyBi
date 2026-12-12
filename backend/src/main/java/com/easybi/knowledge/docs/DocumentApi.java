package com.easybi.knowledge.docs;

import com.easybi.graph.query.GraphApi.NodeView;
import java.time.OffsetDateTime;
import java.util.List;
import tools.jackson.databind.JsonNode;

/** Requests and views of knowledge documents and the facts read from them. */
public final class DocumentApi {

    private DocumentApi() {
    }

    /** What the document is: a change request, a specification, a policy, a glossary or anything else. */
    public enum Kind { CR, SPEC, POLICY, GLOSSARY, OTHER }

    public enum FactKind { TERM, METRIC, TABLE, COLUMN, JOIN, CHANGE }

    public enum FactStatus { PENDING, APPROVED, REJECTED }

    public enum Decision { APPROVE, REJECT }

    /** How far reading has got, and how many facts wait, were approved or rejected. */
    public record DocumentView(long id, long schemaId, String schema, String title, Kind kind, String fileName,
                               String contentType, long sizeBytes, Integer pages, int chars, int chunks,
                               String readStatus, int readCalls, int readTokens, int readChunks, int factsFound,
                               int factsDropped, String readError, String readBy, OffsetDateTime readStartedAt,
                               OffsetDateTime readFinishedAt, String uploadedBy, OffsetDateTime uploadedAt,
                               int pending, int approved, int rejected) {
    }

    /**
     * One fact. {@code payload} depends on the kind (see the README). {@code table}/{@code column} are the catalog
     * objects it was matched to; {@code current} is their description now, so a reviewer sees what would change.
     * {@code problem} says why approving would fail (an unknown table, a formula that does not compile).
     */
    public record FactView(long id, long documentId, FactKind kind, FactStatus status, JsonNode payload, int chunk,
                           Integer page, String quote, Long tableId, String table, Long columnId, String current,
                           String problem, String appliedRef, String decidedBy, OffsetDateTime decidedAt,
                           String note) {
    }

    public record FactPage(List<FactView> items, int page, int size, long total) {
    }

    /** Approve (with the payload as edited, when given) or reject a fact. */
    public record FactDecision(Decision decision, JsonNode payload, String note) {
    }

    public record Excerpt(int chunk, Integer page, String text) {
    }

    /** A table the document names: matched to the catalog, or not (a new table, or a typo). */
    public record ImpactTable(Long id, String name, boolean known, List<FactKind> facts) {
    }

    public record ImpactTerm(long id, String key, String name, String status) {
    }

    /** What a change request touches: its tables and what depends on them. */
    public record DocumentImpact(List<ImpactTable> tables, List<NodeView> datasets, List<NodeView> reports,
                                 List<NodeView> dashboards, List<ImpactTerm> terms, boolean truncated) {
    }
}
