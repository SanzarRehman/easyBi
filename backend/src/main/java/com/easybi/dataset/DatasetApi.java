package com.easybi.dataset;

import com.easybi.dataset.CatalogLookup.Direction;
import com.easybi.dataset.DatasetModel.Aggregation;
import com.easybi.dataset.DatasetModel.Cardinality;
import com.easybi.dataset.DatasetModel.DataKind;
import com.easybi.dataset.DatasetModel.FieldFormat;
import com.easybi.dataset.DatasetModel.FieldRole;
import com.easybi.dataset.DatasetModel.JoinColumn;
import com.easybi.dataset.DatasetModel.JoinType;
import com.easybi.dataset.DatasetModel.Relationship;
import com.easybi.dataset.DatasetModel.Status;
import java.time.OffsetDateTime;
import java.util.List;

/** Request and response shapes of the dataset API. */
public final class DatasetApi {

    private DatasetApi() {
    }

    /**
     * Create or replace a dataset. {@code tables} are listed parents first; the first one is the base table and has
     * no parent. {@code fields} may be omitted (null) to expose every column with suggested names, roles and
     * aggregations. {@code workspaceId} is only read on create. {@code calculatedFields} are formulas over the
     * fields; on update, null keeps the dataset's current ones and an empty list removes them.
     */
    public record DatasetRequest(Long workspaceId, String name, String description, List<TableRequest> tables,
                                 List<FieldRequest> fields, List<CalculatedFieldRequest> calculatedFields) {
        public DatasetRequest(Long workspaceId, String name, String description, List<TableRequest> tables,
                              List<FieldRequest> fields) {
            this(workspaceId, name, description, tables, fields, null);
        }
    }

    /**
     * A calculated field: {@code expression} in the formula language (fields as {@code [name]}). {@code role},
     * {@code aggregation} and {@code format} default from the formula: aggregate formulas are measures; row-level
     * numbers are SUM measures, other row-level values dimensions.
     */
    public record CalculatedFieldRequest(String name, String label, String description, String expression,
                                         FieldRole role, Aggregation aggregation, FieldFormat format) {
    }

    /** ROW: computed per row (a dimension, or aggregated as a measure); AGGREGATE: computed over groups. */
    public enum CalculationKind { ROW, AGGREGATE }

    /**
     * A calculated field as the caller sees it. {@code dataType} and {@code kind} are null and {@code error} is set
     * when the formula no longer checks (for example a field it uses was removed); {@code access} is HIDDEN when it
     * uses a field the caller may not use.
     */
    public record CalculatedFieldView(String name, String label, String description, String expression,
                                      FieldRole role, Aggregation aggregation, FieldFormat format, DataKind dataType,
                                      CalculationKind kind, List<String> references, FieldAccess access,
                                      com.easybi.common.ApiError error) {
    }

    /**
     * One table of the dataset. {@code alias} defaults to the table name in snake case. For joined tables,
     * {@code joinColumns} may be omitted when exactly one foreign key links the table to its parent; then the
     * cardinality is derived from the key. Joins that follow no foreign key need {@code joinColumns},
     * {@code joinType} and {@code cardinality}. {@code joinType} defaults to LEFT for foreign-key joins.
     */
    public record TableRequest(String alias, Long tableId, String parentAlias, JoinType joinType,
                               Cardinality cardinality, List<JoinColumn> joinColumns) {
    }

    /** {@code name} defaults from the column; label, role, aggregation and format default to suggestions. */
    public record FieldRequest(String name, String tableAlias, String column, String label, String description,
                               FieldRole role, Aggregation aggregation, FieldFormat format) {
    }

    public record DatasetSummary(long id, long workspaceId, String workspaceName, String name, String description,
                                 Status status, long baseTableId, String baseTable, int tableCount, int fieldCount,
                                 String createdBy, OffsetDateTime createdAt, String updatedBy,
                                 OffsetDateTime updatedAt, String key) {
    }

    /** What the caller may do with a field: VISIBLE, MASKED (count only) or HIDDEN (not usable). */
    public enum FieldAccess { VISIBLE, MASKED, HIDDEN }

    public record TableView(String alias, long tableId, String schema, String table, boolean active,
                            String parentAlias, JoinType joinType, Cardinality cardinality, Relationship relationship,
                            String constraintName, List<JoinColumn> joinColumns) {
    }

    public record FieldView(String name, String tableAlias, String column, String label, String description,
                            FieldRole role, Aggregation aggregation, FieldFormat format, DataKind dataType,
                            String sourceType, boolean columnExists, FieldAccess access) {
    }

    public record DatasetDetail(long id, long workspaceId, String name, String description, Status status,
                                int revision, String myRole, List<TableView> tables, List<FieldView> fields,
                                List<String> warnings, String createdBy, OffsetDateTime createdAt, String updatedBy,
                                OffsetDateTime updatedAt, String publishedBy, OffsetDateTime publishedAt,
                                List<UnverifiedJoin> unverifiedJoins, List<CalculatedFieldView> calculatedFields,
                                String key) {
    }

    /** Result of validating a request without saving it. */
    public record Validation(List<TableView> tables, List<FieldView> fields, List<String> warnings,
                             List<UnverifiedJoin> unverifiedJoins, List<CalculatedFieldView> calculatedFields) {
    }

    /**
     * A join of the dataset that no VERIFIED relationship backs (KG-10): neither a declared foreign key nor an approved
     * or human-defined relationship. {@code relationshipId} and {@code relationshipState} describe a registry entry
     * for the same columns when there is one (PENDING_REVIEW, INFERRED or REJECTED).
     */
    public record UnverifiedJoin(String alias, String parentAlias, long parentTableId, String parentTable,
                                 List<String> parentColumns, long tableId, String table, List<String> columns,
                                 Cardinality cardinality, Relationship relationship, Long relationshipId,
                                 String relationshipState) {
    }

    /** Publishing a dataset with unverified joins needs {@code acknowledgeUnverifiedJoins: true}. */
    public record PublishRequest(Boolean acknowledgeUnverifiedJoins) {
    }

    // ---- suggestions ----------------------------------------------------------------------------------------------

    public record FieldSuggestion(String name, String column, String label, FieldRole role, Aggregation aggregation,
                                  FieldFormat format, DataKind dataType, String sourceType) {
    }

    /**
     * A table that can join {@code tableId} as its child through a foreign key. OUTGOING: the table's own key points
     * at it; INCOMING: its key points at the table.
     */
    public record JoinSuggestion(long tableId, String schema, String table, String alias, Direction direction,
                                 String constraintName, List<JoinColumn> joinColumns, Cardinality cardinality,
                                 JoinType joinType, List<FieldSuggestion> fields) {
    }

    public record Suggestions(long tableId, String schema, String table, String objectType, Long rowEstimate,
                              String alias, List<FieldSuggestion> fields, List<JoinSuggestion> joins) {
    }
}
