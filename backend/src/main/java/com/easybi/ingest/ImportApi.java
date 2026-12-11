package com.easybi.ingest;

import com.easybi.ingest.ImportRepository.Frequency;
import com.easybi.ingest.ImportRepository.RunStatus;
import com.easybi.ingest.ImportRepository.Trigger;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

/** Request and response shapes of imported tables (files and APIs). */
public final class ImportApi {

    private ImportApi() {
    }

    /** A column as it will be imported; {@code format} is the date pattern used, if any. */
    public record ColumnView(String name, String sourceName, ColumnType type, String format, boolean nullable) {
    }

    /**
     * The first rows as read (raw text, not converted) with the inferred columns. {@code detected} reports what
     * was detected (delimiter, encoding).
     */
    public record Preview(List<ColumnView> columns, List<List<String>> rows, Map<String, Object> detected) {
    }

    /** {@code previewError} is set (and {@code preview} null) when the default options cannot read the file. */
    public record UploadView(String uploadId, String fileName, long sizeBytes, List<String> sheets,
                             Preview preview, String previewError) {
    }

    /** Parse options of a file (the type's table fields, e.g. delimiter, sheet, hasHeader). */
    public record PreviewRequest(Map<String, Object> options) {
    }

    /**
     * Overrides one inferred column, matched by {@code sourceName}: new name, type or date format, or
     * {@code skip: true} to leave it out.
     */
    public record ColumnRequest(String sourceName, String name, ColumnType type, String format, Boolean skip) {
    }

    public record FileImportRequest(String tableName, List<ColumnRequest> columns, Map<String, Object> options) {
    }

    /** One API request: the type's table fields (path, method, recordsPath, pagination, ...). */
    public record ApiPreviewRequest(Map<String, Object> request) {
    }

    public record ApiImportRequest(String tableName, Map<String, Object> request, List<ColumnRequest> columns,
                                   ScheduleRequest schedule) {
    }

    /** {@code time} HH:mm (DAILY and WEEKLY; HOURLY uses its minutes), {@code day} MONDAY..SUNDAY (WEEKLY). */
    public record ScheduleRequest(Frequency frequency, String time, String day) {
    }

    public record ScheduleView(Frequency frequency, String time, String day, OffsetDateTime nextRunAt,
                               boolean schedulable, String timeZone) {
    }

    public record TableView(long id, String tableName, String sourceKind, String sourceName, Long rowCount,
                            List<ColumnSpec> columns, Map<String, Object> options, ScheduleView schedule,
                            OffsetDateTime lastRefreshAt, RunStatus lastStatus, String lastError,
                            String canonicalId, Long catalogTableId, OffsetDateTime createdAt,
                            OffsetDateTime updatedAt) {
    }

    public record RunView(long id, long connectionId, String tableName, Trigger trigger, RunStatus status,
                          Long rowsLoaded, Long millis, String error, String startedBy, OffsetDateTime startedAt,
                          OffsetDateTime finishedAt) {

        static RunView of(ImportRepository.Run r) {
            return new RunView(r.id(), r.connectionId(), r.tableName(), r.trigger(), r.status(), r.rowsLoaded(),
                    r.millis(), r.error(), r.startedBy(), r.startedAt(), r.finishedAt());
        }
    }
}
