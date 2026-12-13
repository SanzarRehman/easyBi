package com.easybi.setup;

/**
 * What the setup flow knows about one connection and (when chosen) one of its schemas: the input of
 * {@link SetupSteps}. Counts follow the knowledge readiness: "described" includes AI drafts, "reviewed" only database
 * comments and approved AI text. Built with fluent setters so callers and tests name only what matters to them.
 */
public final class SetupFacts {

    String connectionStatus = "ACTIVE";
    Boolean lastTestOk;
    boolean imported;
    long connectionTables;
    String scanStatus;
    String scanError;

    boolean schemaChosen;
    boolean inScope = true;
    int tables;
    int columns;
    int foreignKeys;
    int described;
    int reviewed;
    int columnDrafts;

    boolean describeAvailable;
    String describeJobStatus;
    int describeProcessed;
    int describeTotal;
    boolean otherDescribeJobRunning;

    int joinsVerified;
    int joinsPending;
    int ambiguitiesOpen;
    int tablesWithRows;
    int linkedTables;
    boolean joinCheckRunning;

    int termsApproved;
    int termsInReview;
    int metrics;

    boolean askAvailable;

    /** ACTIVE, DISABLED or ERROR. */
    public SetupFacts connection(String status, Boolean lastTestOk, boolean imported, long tables) {
        this.connectionStatus = status;
        this.lastTestOk = lastTestOk;
        this.imported = imported;
        this.connectionTables = tables;
        return this;
    }

    /** The connection's latest scan: RUNNING, SUCCEEDED, FAILED, or null when it was never scanned. */
    public SetupFacts scan(String status, String error) {
        this.scanStatus = status;
        this.scanError = error;
        return this;
    }

    /** A schema is chosen; {@code inScope}: it matches the graph scope (joins are discovered and checked there). */
    public SetupFacts schema(boolean inScope, int tables, int columns, int foreignKeys) {
        this.schemaChosen = true;
        this.inScope = inScope;
        this.tables = tables;
        this.columns = columns;
        this.foreignKeys = foreignKeys;
        return this;
    }

    public SetupFacts descriptions(int described, int reviewed, int columnDrafts) {
        this.described = described;
        this.reviewed = reviewed;
        this.columnDrafts = columnDrafts;
        return this;
    }

    /** {@code available}: the metadata AI channel is on. {@code jobStatus}: the schema's latest description job. */
    public SetupFacts describeJob(boolean available, String jobStatus, int processed, int total,
                                  boolean otherRunning) {
        this.describeAvailable = available;
        this.describeJobStatus = jobStatus;
        this.describeProcessed = processed;
        this.describeTotal = total;
        this.otherDescribeJobRunning = otherRunning;
        return this;
    }

    public SetupFacts joins(int verified, int pending, int ambiguitiesOpen, boolean checkRunning) {
        this.joinsVerified = verified;
        this.joinsPending = pending;
        this.ambiguitiesOpen = ambiguitiesOpen;
        this.joinCheckRunning = checkRunning;
        return this;
    }

    /** Tables with rows (or not profiled), and those of them that have a verified join. */
    public SetupFacts linked(int tablesWithRows, int linkedTables) {
        this.tablesWithRows = tablesWithRows;
        this.linkedTables = linkedTables;
        return this;
    }

    public SetupFacts terms(int approved, int inReview, int metrics) {
        this.termsApproved = approved;
        this.termsInReview = inReview;
        this.metrics = metrics;
        return this;
    }

    public SetupFacts ask(boolean available) {
        this.askAvailable = available;
        return this;
    }
}
