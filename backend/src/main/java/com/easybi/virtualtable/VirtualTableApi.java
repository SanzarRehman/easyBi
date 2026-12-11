package com.easybi.virtualtable;

import java.time.OffsetDateTime;
import java.util.List;

/** Request and response shapes of custom SQL tables. */
public final class VirtualTableApi {

    private VirtualTableApi() {
    }

    public enum Status { OK, SOURCE_CHANGED, ERROR }

    /** A column as discovered: {@code dataType} is the catalog type (integer, numeric, text, date, timestamp...). */
    public record Column(String name, String dataType, boolean nullable) {
    }

    /** What changed in the last refresh that found a difference. {@code changed} lists columns whose type changed. */
    public record Drift(List<String> added, List<String> removed, List<String> changed) {
        public boolean empty() {
            return added.isEmpty() && removed.isEmpty() && changed.isEmpty();
        }
    }

    public record CreateRequest(Long connectionId, String name, String description, String sql) {
    }

    /** The name never changes (datasets and policies refer to it); description and SQL do. */
    public record UpdateRequest(String description, String sql) {
    }

    public record ValidateRequest(Long connectionId, String sql) {
    }

    /** A check without saving: the columns the SQL returns, the tables it reads and warnings. */
    public record Validation(List<Column> columns, List<String> tables, List<String> warnings) {
    }

    public record VirtualTableView(long id, long connectionId, String connectionKey, String connectionName,
                                   String name, String description, String sql, Status status, List<Column> columns,
                                   Drift drift, String lastError, OffsetDateTime checkedAt, Long catalogTableId,
                                   String schema, long datasetCount, List<String> warnings, String createdBy,
                                   OffsetDateTime createdAt, String updatedBy, OffsetDateTime updatedAt) {
    }
}
