package com.easybi.ai.describe;

import com.easybi.knowledge.KnowledgeModel.ColumnRole;
import com.easybi.knowledge.KnowledgeModel.TableKind;
import com.easybi.knowledge.KnowledgeModel.ValueMeaning;
import java.time.OffsetDateTime;
import java.util.List;

/** Request and response shapes of the AI description API. */
public final class DescriptionApi {

    private DescriptionApi() {
    }

    public enum ReviewStatus { APPROVED, REJECTED }

    /**
     * A table's database comment and AI description side by side. {@code aiStatus} is NONE, SUGGESTED, APPROVED or
     * REJECTED; {@code aiDescription} is null when there is none (or it was rejected). {@code kind} and
     * {@code grain} follow the description's review state.
     */
    public record DescriptionView(long tableId, long schemaId, String schema, String table, String objectType,
                                  String comment, String aiDescription, String aiStatus, String aiModel,
                                  OffsetDateTime generatedAt, String reviewedBy, OffsetDateTime reviewedAt,
                                  TableKind kind, String grain, List<ColumnDescription> columns) {
    }

    /** A column's comment and AI description, with the role, unit and code meanings drafted or reviewed with it. */
    public record ColumnDescription(String name, String dataType, String comment, String aiDescription,
                                    String aiStatus, ColumnRole role, String unit, List<ValueMeaning> values,
                                    String reviewedBy, OffsetDateTime reviewedAt) {

        public ColumnDescription(String name, String dataType, String comment, String aiDescription,
                                 String aiStatus) {
            this(name, dataType, comment, aiDescription, aiStatus, null, null, List.of(), null, null);
        }
    }

    /**
     * Review of a table's suggestion. {@code status} null leaves the table description alone (columns only).
     * APPROVED keeps the suggestion, or saves {@code description} when given (an edit). REJECTED discards it.
     * {@code columns} null applies {@code status} to every column with a pending (SUGGESTED) description.
     */
    public record ReviewRequest(ReviewStatus status, String description, TableKind kind, String grain,
                                List<ColumnReview> columns) {

        public ReviewRequest(ReviewStatus status, String description, List<ColumnReview> columns) {
            this(status, description, null, null, columns);
        }
    }

    /**
     * Review of one column. On APPROVED, {@code description}, {@code role}, {@code unit} and {@code values} replace
     * the draft when given and keep it when null (an empty {@code values} list clears the meanings).
     */
    public record ColumnReview(String name, ReviewStatus status, String description, ColumnRole role, String unit,
                               List<ValueMeaning> values) {

        public ColumnReview(String name, ReviewStatus status, String description) {
            this(name, status, description, null, null, null);
        }
    }

    /**
     * What a background job does.
     * <ul>
     *   <li>MISSING: tables that have no AI description yet.</li>
     *   <li>REFRESH_DRAFTS: those, and tables whose description is a draft nobody reviewed (approved and rejected
     *   ones are kept).</li>
     * </ul>
     */
    public enum JobMode { MISSING, REFRESH_DRAFTS }

    /**
     * Background generation: {@code schemaId} null means every schema. {@code profileFirst} (default true) profiles
     * a table before describing it when it has no profile yet. {@code tokenBudget}: the job stops once the model has
     * used this many tokens (null: no limit).
     */
    public record JobRequest(Long schemaId, Boolean onlyWithoutComment, JobMode mode, Boolean profileFirst,
                             Long tokenBudget) {

        public JobRequest(Long schemaId, Boolean onlyWithoutComment) {
            this(schemaId, onlyWithoutComment, null, null, null);
        }
    }

    /** {@code status}: RUNNING, SUCCEEDED, FAILED, CANCELLED or BUDGET_REACHED. */
    public record JobView(long id, Long schemaId, String schema, boolean onlyWithoutComment, String status,
                          String triggeredBy, int totalTables, int processed, int described, int failed,
                          boolean cancelRequested, OffsetDateTime startedAt, OffsetDateTime finishedAt,
                          String lastError, JobMode mode, boolean profileFirst, Long tokenBudget, long tokensUsed) {
    }
}
