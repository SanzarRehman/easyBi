package com.easybi.ai.describe;

import java.time.OffsetDateTime;
import java.util.List;

/** Request and response shapes of the AI description API. */
public final class DescriptionApi {

    private DescriptionApi() {
    }

    public enum ReviewStatus { APPROVED, REJECTED }

    /**
     * A table's database comment and AI description side by side. {@code aiStatus} is NONE, SUGGESTED, APPROVED or
     * REJECTED; {@code aiDescription} is null when there is none (or it was rejected).
     */
    public record DescriptionView(long tableId, long schemaId, String schema, String table, String objectType,
                                  String comment, String aiDescription, String aiStatus, String aiModel,
                                  OffsetDateTime generatedAt, String reviewedBy, OffsetDateTime reviewedAt,
                                  List<ColumnDescription> columns) {
    }

    public record ColumnDescription(String name, String dataType, String comment, String aiDescription,
                                    String aiStatus) {
    }

    /**
     * Review of a table's suggestion. {@code status} null leaves the table description alone (columns only).
     * APPROVED keeps the suggestion, or saves {@code description} when given (an edit). REJECTED discards it.
     * {@code columns} null applies {@code status} to every column with a pending (SUGGESTED) description.
     */
    public record ReviewRequest(ReviewStatus status, String description, List<ColumnReview> columns) {
    }

    public record ColumnReview(String name, ReviewStatus status, String description) {
    }

    /** Background generation: {@code schemaId} null means every schema. */
    public record JobRequest(Long schemaId, Boolean onlyWithoutComment) {
    }

    /** {@code status}: RUNNING, SUCCEEDED, FAILED or CANCELLED. */
    public record JobView(long id, Long schemaId, String schema, boolean onlyWithoutComment, String status,
                          String triggeredBy, int totalTables, int processed, int described, int failed,
                          boolean cancelRequested, OffsetDateTime startedAt, OffsetDateTime finishedAt,
                          String lastError) {
    }
}
