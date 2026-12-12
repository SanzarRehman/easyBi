package com.easybi.metadataio.knowledge;

import com.easybi.dataset.DatasetApi.FieldRequest;
import com.easybi.dataset.DatasetApi.CalculatedFieldRequest;
import com.easybi.dataset.DatasetModel.Cardinality;
import com.easybi.dataset.DatasetModel.JoinColumn;
import com.easybi.dataset.DatasetModel.JoinType;
import com.easybi.dataset.DatasetModel.RangeCondition;
import com.easybi.query.QueryDefinition;
import java.time.OffsetDateTime;
import java.util.List;

/**
 * A knowledge pack: what has been prepared for questions about the schemas of one connection, as a versioned JSON
 * document. It holds only reviewed knowledge (approved descriptions, kinds, roles, units and code meanings;
 * verified and rejected joins; preferred join paths; glossary meanings; verified examples) and refers to everything
 * by name (schema, table, column) or stable key (glossary terms, workspaces, datasets): never numeric ids, data
 * rows or secrets. Glossary terms themselves travel with the glossary export or a bundle; the pack carries their
 * meaning (kind, rule, relations).
 */
public final class KnowledgePack {

    public static final String FORMAT = "easybi-knowledge-pack";
    public static final int VERSION = 1;

    private KnowledgePack() {
    }

    public record Pack(String format, Integer version, OffsetDateTime exportedAt, String exportedBy,
                       String connection, List<Schema> schemas, List<Table> tables,
                       List<Relationship> relationships, List<JoinPreference> joinPreferences,
                       List<TermMeaning> ontology, List<Example> examples) {
    }

    /** {@code aiUse}: what Ask may read in the schema (DRAFTS or APPROVED_ONLY). */
    public record Schema(String schema, String aiUse) {
    }

    /** A table's reviewed knowledge; {@code columns} only those with reviewed knowledge. */
    public record Table(String schema, String table, String description, String kind, String grain,
                        List<Column> columns) {
    }

    public record Column(String column, String description, String role, String unit, List<ValueMeaning> values) {
    }

    public record ValueMeaning(String value, String meaning) {
    }

    public record TableRef(String schema, String table) {
    }

    /** One side of a join: a table and its columns, in order. */
    public record End(String schema, String table, List<String> columns) {
    }

    /** {@code state}: VERIFIED (use it) or REJECTED (never suggest it again). */
    public record Relationship(End from, End to, com.easybi.graph.relationship.RelationshipModel.Cardinality cardinality,
                               String state, String note) {
    }

    /** The joins of a preferred path between two tables, each by its ends. */
    public record JoinPreference(List<PathJoin> path, String note) {
    }

    public record PathJoin(End from, End to) {
    }

    /** What a glossary term means: its kind, the table it is about or computed on, its rule and its relations. */
    public record TermMeaning(String term, String kind, TableRef table, String expression, String filter, String unit,
                              List<TermRelation> relations) {
    }

    public record TermRelation(String relation, String term) {
    }

    /**
     * A verified example: on a dataset (by key) or on a proposed dataset whose tables are named, never numbered.
     * {@code query} has no datasetId.
     */
    public record Example(String workspace, String question, String dataset, ProposedDataset proposedDataset,
                          QueryDefinition query, String title, String note, String status) {
    }

    public record ProposedDataset(String name, List<ProposedTable> tables, List<FieldRequest> fields,
                                  List<CalculatedFieldRequest> calculatedFields) {
    }

    public record ProposedTable(String alias, String schema, String table, String parentAlias, JoinType joinType,
                                Cardinality cardinality, List<JoinColumn> joinColumns,
                                List<RangeCondition> rangeConditions) {
    }
}
