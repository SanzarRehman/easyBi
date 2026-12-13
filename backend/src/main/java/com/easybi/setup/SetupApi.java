package com.easybi.setup;

import com.easybi.catalog.CatalogViews.ScanJobView;
import com.easybi.knowledge.KnowledgeApi.JoinCheckView;
import com.easybi.setup.SetupSteps.Step;
import com.easybi.setup.SetupSteps.StepId;
import java.time.OffsetDateTime;
import java.util.List;

/** Response shapes of the guided setup flow ({@code /api/setup}). */
public final class SetupApi {

    private SetupApi() {
    }

    /**
     * A connection as the setup flow shows it. {@code imported}: its data is loaded into the managed data store (files,
     * APIs, database copies) instead of queried live. {@code lastError} only for administrators.
     */
    public record ConnectionSummary(long id, String key, String name, String type, String typeDisplayName,
                                    String category, boolean imported, String status, OffsetDateTime lastTestedAt,
                                    Boolean lastTestOk, String lastError, long tables) {
    }

    /**
     * One schema of a connection with its progress: {@code requiredDone} of {@code requiredTotal} required steps,
     * {@code next} the step to work on. {@code inScope}: it matches the graph scope.
     */
    public record SchemaSummary(long id, String name, int tables, int described, int reviewed, boolean inScope,
                                int requiredDone, int requiredTotal, boolean ready, StepId next) {
    }

    /** {@code describe}: the metadata AI channel is on; {@code ask}: the interactive one. */
    public record AiAvailability(boolean describe, boolean ask) {
    }

    /** {@code canManage}: may test, scan and prepare (admins); {@code canConfigureAi}: may open Admin → AI settings. */
    public record Permissions(boolean canManage, boolean canConfigureAi) {
    }

    public record ConnectionSetup(ConnectionSummary connection, ScanJobView lastScan, List<SchemaSummary> schemas,
                                  int schemasReady) {
    }

    /** Every connection with its schemas' progress. */
    public record Overview(List<ConnectionSetup> connections, AiAvailability ai, Permissions permissions) {
    }

    /** The schema's latest AI description job. */
    public record DescribeJob(long id, String status, int totalTables, int processed, int described, int failed,
                              OffsetDateTime startedAt, OffsetDateTime finishedAt, String lastError) {
    }

    /**
     * The counts behind the steps of one schema. Tables: {@code described} includes AI drafts, {@code reviewed} only
     * database comments and approved AI text, {@code tableDrafts} the difference and {@code missing} those without
     * any description; the same for columns. Joins: {@code ambiguitiesOpen} are table pairs where Ask had to ask
     * which way to join and no preferred path is set. Terms: approved, in review and metrics mapped to or computed
     * on the schema.
     */
    public record SchemaDetail(String aiUse, int score, int tables, int columns, int foreignKeys, int profiled,
                               int described, int reviewed, int tableDrafts, int missing, int columnsDescribed,
                               int columnsReviewed, int columnDrafts, int joinsVerified, int joinsPending,
                               int tablesWithRows, int linkedTables, int ambiguitiesOpen, int ambiguitiesResolved,
                               int preferredPaths, int termsApproved, int termsInReview, int metrics) {
    }

    /**
     * The flow for one connection and schema ({@code schema} null when the connection has none yet). {@code schemas}
     * feeds the schema picker. Jobs: the connection's latest scan, the schema's latest description job and join
     * check, and whether a description job of another schema runs (only one runs at a time).
     */
    public record Status(ConnectionSummary connection, List<SchemaSummary> schemas, SchemaSummary schema,
                         ScanJobView lastScan, DescribeJob describeJob, boolean otherDescribeJobRunning,
                         JoinCheckView joinCheck, SchemaDetail detail, AiAvailability ai, Permissions permissions,
                         List<Step> steps, StepId next, int requiredDone, int requiredTotal, boolean ready) {
    }
}
