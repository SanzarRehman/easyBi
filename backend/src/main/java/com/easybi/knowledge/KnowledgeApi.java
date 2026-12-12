package com.easybi.knowledge;

import com.easybi.knowledge.KnowledgeModel.AiUse;
import com.easybi.knowledge.KnowledgeModel.ColumnRole;
import com.easybi.knowledge.KnowledgeModel.ValueMeaning;
import java.util.List;

/** Request and response shapes of the knowledge preparation API ({@code /api/knowledge}). */
public final class KnowledgeApi {

    private KnowledgeApi() {
    }

    /**
     * How prepared one schema is for questions. Counts are of active tables and their columns; "described" includes
     * AI drafts, "reviewed" only database comments and approved AI text. {@code linkedTables}: tables with rows
     * (or not profiled) that have at least one verified join. {@code score}: 0 to 100.
     */
    public record Readiness(long schemaId, String schema, AiUse aiUse, int tables, int profiled, int emptyTables,
                            int described, int reviewed, int columns, int columnsDescribed, int columnsReviewed,
                            int joinsVerified, int joinsPending, int tablesWithRows, int linkedTables,
                            int glossaryMappings, int score) {
    }

    public enum InboxType { DESCRIPTION, JOIN }

    /**
     * One thing awaiting review. DESCRIPTION: {@code id} is the table id, {@code pendingColumns} its columns still
     * in draft. JOIN: {@code id} is the relationship id. {@code usage}: queries in the last 90 days that read the
     * table(s); {@code confidence} only for joins.
     */
    public record InboxItem(InboxType type, long id, String schema, String title, String detail, Double confidence,
                            long usage, int pendingColumns, Boolean emptyWhenProfiled) {
    }

    public record InboxPage(List<InboxItem> items, int page, int size, long total) {
    }

    public enum Decision { APPROVE, REJECT }

    public record ItemRef(InboxType type, long id) {
    }

    /** Approve or reject many items at once; each is decided on its own. */
    public record DecideRequest(List<ItemRef> items, Decision decision) {
    }

    public record Failure(InboxType type, long id, String error) {
    }

    public record DecideResult(int done, List<Failure> failed) {
    }

    /** A drafted or reviewed meaning of a column name, and how many columns carry it. */
    public record NameMeaning(String description, ColumnRole role, int columns) {
    }

    /** A column name repeated across tables of a schema, with its meanings so far. */
    public record ColumnName(String name, int columns, int described, int reviewed, List<NameMeaning> meanings) {
    }

    public record ColumnNamePage(List<ColumnName> items, int page, int size, long total) {
    }

    /**
     * Gives every column of this name in the schema the same reviewed meaning. {@code tableIds} limits it to those
     * tables; {@code overwriteReviewed} also replaces columns a reviewer already approved (default false).
     */
    public record ApplyName(long schemaId, String name, String description, ColumnRole role, String unit,
                            List<ValueMeaning> values, List<Long> tableIds, Boolean overwriteReviewed) {
    }

    public record ApplyResult(int columns) {
    }

    public record AiUseRequest(AiUse aiUse) {
    }

    /**
     * A join typed as text: {@code orders.customer_id = customer.id}, with schema prefixes when needed
     * ({@code sales.orders.customer_id}) and several columns as {@code orders.(a, b) = other.(x, y)}. Tables without
     * a schema are looked up in {@code schemaId}'s schema.
     */
    public record TypedJoin(Long schemaId, String text, String note) {
    }
}
