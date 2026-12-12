package com.easybi.metadataio;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

/** Shapes of metadata imports: the plan of a dry run or an apply, and the job history. */
public final class ImportApi {

    private ImportApi() {
    }

    public enum Artifact { GLOSSARY, CATALOG, RELATIONSHIPS, BUNDLE, KNOWLEDGE }

    public enum Format { XLSX, CSV, JSON }

    /** DRY_RUN: plan only, nothing is kept. APPLY: the plan is carried out in one transaction. */
    public enum Mode { DRY_RUN, APPLY }

    public enum Status { SUCCEEDED, FAILED }

    /**
     * What happens to one row. CONFLICT: the row clashes with what exists (a name taken under another key, a
     * deprecated term, a rejected relationship); ERROR: the row is invalid or refers to something missing.
     */
    public enum Action { CREATE, UPDATE, UNCHANGED, CONFLICT, ERROR }

    /**
     * One row of the plan. {@code sheet} is the sheet (XLSX), "csv" or the bundle section; {@code row} the 1-based
     * row number in it, header excluded (bundle: the position in its list). {@code ref} names the object with stable
     * references (keys, connection/schema/table). {@code changes} lists the fields an UPDATE changes.
     */
    public record PlanRow(String sheet, int row, String objectType, String ref, Action action, String reason,
                          List<String> changes) {
        public PlanRow {
            changes = changes == null ? List.of() : List.copyOf(changes);
        }
    }

    /** Totals per action. */
    public record Counts(int total, int create, int update, int unchanged, int conflict, int error) {
        public static Counts of(List<PlanRow> rows) {
            int[] n = new int[Action.values().length];
            rows.forEach(r -> n[r.action().ordinal()]++);
            return new Counts(rows.size(), n[0], n[1], n[2], n[3], n[4]);
        }

        public boolean clean() {
            return conflict == 0 && error == 0;
        }
    }

    /**
     * An import attempt. {@code applied}: the changes were committed. {@code error}: why the import as a whole did
     * not apply (a file that cannot be read, blocking rows without {@code skipErrors}, an unexpected failure).
     */
    public record ImportJob(long id, Artifact artifact, Format format, Mode mode, Status status, boolean applied,
                            String fileName, long fileSize, String fileSha256, Map<String, Object> options,
                            Counts counts, String error, String username, OffsetDateTime startedAt,
                            OffsetDateTime finishedAt, List<PlanRow> plan) {
    }

    /** A job in lists: without its plan. */
    public record ImportJobSummary(long id, Artifact artifact, Format format, Mode mode, Status status,
                                   boolean applied, String fileName, long fileSize, Counts counts, String error,
                                   String username, OffsetDateTime startedAt, OffsetDateTime finishedAt) {
    }
}
