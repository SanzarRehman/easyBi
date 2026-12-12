package com.easybi.knowledge;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Prepared knowledge about catalog tables and columns, beyond names and types: what a table is and what one row of
 * it is, how each column is used and what its code values mean. Drafted by the AI with the description and reviewed
 * with it; a database comment always wins over an AI description.
 */
public final class KnowledgeModel {

    private KnowledgeModel() {
    }

    /** What sort of table it is. */
    public enum TableKind {
        /** Events or transactions: one row per thing that happened (orders, task executions, payments). */
        FACT,
        /** Things the business talks about, with their attributes (customers, processes, deployments). */
        ENTITY,
        /** A short list of codes and their labels (types, statuses, categories). */
        LOOKUP,
        /** Links rows of two other tables, many to many (memberships, assignments). */
        BRIDGE,
        /** Past states, an audit trail or an archive of other rows. */
        HISTORY,
        /** Settings, definitions or properties of the system rather than business data. */
        CONFIG,
        /** Internal plumbing: locks, queues, schema versions, job bookkeeping. */
        TECHNICAL,
        OTHER;

        public static TableKind parse(String value) {
            return parseEnum(TableKind.class, value);
        }
    }

    /** How a column is used in a question. */
    public enum ColumnRole {
        /** The table's own row identifier. */
        IDENTIFIER,
        /** Points to a row of another table. */
        REFERENCE,
        /** A category, status or type code with a small set of values. */
        CODE,
        /** A human-readable name or label, good for grouping and display. */
        NAME,
        /** Free text. */
        TEXT,
        /** An amount or quantity to sum or average. */
        MEASURE,
        DATE,
        TIMESTAMP,
        /** Yes or no. */
        FLAG,
        /** A revision or optimistic-lock counter. */
        VERSION,
        /** Internal plumbing, rarely useful in an answer. */
        TECHNICAL,
        OTHER;

        public static ColumnRole parse(String value) {
            return parseEnum(ColumnRole.class, value);
        }
    }

    /** What the answering AI may use of a schema's AI knowledge. */
    public enum AiUse {
        /** Drafts nobody reviewed yet too, marked as drafts (the default). */
        DRAFTS,
        /** Only database comments and reviewed AI knowledge. */
        APPROVED_ONLY
    }

    /** The meaning of one code value, as seen in the data. */
    public record ValueMeaning(String value, String meaning) {
    }

    /**
     * What is known about a column. {@code description} is the database comment when there is one, else the AI
     * description unless rejected; {@code source} says which (COMMENT or AI); {@code status} is the AI review state.
     */
    public record ColumnKnowledge(String name, String description, String source, String status, ColumnRole role,
                                  String unit, List<ValueMeaning> values) {

        public boolean reviewed() {
            return "COMMENT".equals(source) || "APPROVED".equals(status);
        }
    }

    /**
     * What is known about a table. {@code emptyWhenProfiled} is true when the last profile read no rows, false when
     * it read some, and null when the table has not been profiled. {@code draftsAllowed} is false when the schema
     * allows only reviewed knowledge: unreviewed AI fields are then left out here, and callers must leave out the
     * table's unreviewed AI description too.
     */
    public record TableKnowledge(long tableId, String description, String source, String status, TableKind kind,
                                 String grain, Boolean emptyWhenProfiled, Map<String, ColumnKnowledge> columns,
                                 boolean draftsAllowed) {

        public TableKnowledge(long tableId, String description, String source, String status, TableKind kind,
                              String grain, Boolean emptyWhenProfiled, Map<String, ColumnKnowledge> columns) {
            this(tableId, description, source, status, kind, grain, emptyWhenProfiled, columns, true);
        }

        /** Whether an AI description in this review state may reach the answering model. */
        public boolean aiUsable(String aiStatus) {
            return "APPROVED".equals(aiStatus) || draftsAllowed && "SUGGESTED".equals(aiStatus);
        }

        public ColumnKnowledge column(String name) {
            return columns.get(name);
        }

        public boolean reviewed() {
            return "COMMENT".equals(source) || "APPROVED".equals(status);
        }
    }

    private static <E extends Enum<E>> E parseEnum(Class<E> type, String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Enum.valueOf(type, value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
