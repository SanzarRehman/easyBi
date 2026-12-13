package com.easybi.setup;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * The steps from a database to asking questions, and the state of each, computed from {@link SetupFacts} only (no
 * queries). Required steps are Connect, Scan, Describe, Review and Relationships; Business terms are optional; Ready
 * sums them up. A schema outside the graph scope cannot have discovered or checked joins, so its Relationships step
 * is unavailable and does not count.
 */
public final class SetupSteps {

    public enum StepId { CONNECT, SCAN, DESCRIBE, REVIEW, RELATIONSHIPS, TERMS, READY }

    /** NOT_STARTED: nothing done yet; ATTENTION: started, something to do; UNAVAILABLE: cannot be done now. */
    public enum StepState { DONE, IN_PROGRESS, ATTENTION, NOT_STARTED, UNAVAILABLE }

    /** One step: its state and one plain sentence on why. */
    public record Step(StepId id, StepState state, String message, boolean optional) {
    }

    /**
     * {@code next}: the step to work on (the first required one not done, else optional terms that need attention,
     * else Ready). {@code ready}: every required step that applies is done.
     */
    public record Result(List<Step> steps, StepId next, int requiredDone, int requiredTotal, boolean ready) {
    }

    private static final List<StepId> REQUIRED = List.of(StepId.CONNECT, StepId.SCAN, StepId.DESCRIBE, StepId.REVIEW,
            StepId.RELATIONSHIPS);

    private SetupSteps() {
    }

    public static Result evaluate(SetupFacts f) {
        List<Step> steps = new ArrayList<>();
        steps.add(connect(f));
        steps.add(scan(f));
        steps.add(describe(f));
        steps.add(review(f));
        steps.add(relationships(f));
        steps.add(terms(f));
        int done = 0;
        int total = 0;
        StepId next = null;
        for (Step s : steps) {
            if (!REQUIRED.contains(s.id())) {
                continue;
            }
            if (s.id() == StepId.RELATIONSHIPS && s.state() == StepState.UNAVAILABLE) {
                continue; // out of the graph scope: cannot apply
            }
            total++;
            if (s.state() == StepState.DONE) {
                done++;
            } else if (next == null) {
                next = s.id();
            }
        }
        boolean ready = f.schemaChosen && f.tables > 0 && done == total;
        steps.add(ready(f, ready));
        if (next == null) {
            next = steps.get(StepId.TERMS.ordinal()).state() == StepState.ATTENTION ? StepId.TERMS : StepId.READY;
        }
        return new Result(List.copyOf(steps), next, done, total, ready);
    }

    private static Step connect(SetupFacts f) {
        StepId id = StepId.CONNECT;
        if (Objects.equals(f.connectionStatus, "DISABLED")) {
            return step(id, StepState.ATTENTION, "The connection is disabled. Turn it on to scan and query it.");
        }
        if (Objects.equals(f.connectionStatus, "ERROR")) {
            return step(id, StepState.ATTENTION, "The connection reported an error. Check its settings and test it.");
        }
        if (f.imported) {
            return step(id, StepState.DONE, "Created. Its data is imported into EasyBI.");
        }
        if (Boolean.FALSE.equals(f.lastTestOk)) {
            return step(id, StepState.ATTENTION, "The last connection test failed. Check the settings and test again.");
        }
        if (Boolean.TRUE.equals(f.lastTestOk)) {
            return step(id, StepState.DONE, "Connected and tested.");
        }
        if (Objects.equals(f.scanStatus, "SUCCEEDED") || f.connectionTables > 0) {
            return step(id, StepState.DONE, "Connected. A scan has read it.");
        }
        return step(id, StepState.NOT_STARTED, "Not tested yet. Test the connection before scanning it.");
    }

    private static Step scan(SetupFacts f) {
        StepId id = StepId.SCAN;
        if (Objects.equals(f.scanStatus, "RUNNING")) {
            return step(id, StepState.IN_PROGRESS, "A scan is reading the catalog.");
        }
        if (Objects.equals(f.scanStatus, "FAILED")) {
            String why = f.scanError == null || f.scanError.isBlank() ? "" : ": " + f.scanError;
            return step(id, StepState.ATTENTION, "The last scan failed" + why);
        }
        if (f.connectionTables == 0 && f.tables == 0) {
            return f.imported
                    ? step(id, StepState.NOT_STARTED, "No data imported yet. Upload a file or run the import.")
                    : step(id, StepState.NOT_STARTED, "Not scanned yet. A scan reads the schemas, tables, columns and "
                            + "keys into the catalog.");
        }
        if (f.schemaChosen && f.tables == 0) {
            return step(id, StepState.ATTENTION, "This schema has no tables. Choose another schema or scan again.");
        }
        if (!f.schemaChosen) {
            return step(id, StepState.DONE, count(f.connectionTables, "table") + " in the catalog.");
        }
        return step(id, StepState.DONE, count(f.tables, "table") + " and " + count(f.columns, "column")
                + " in the catalog, " + count(f.foreignKeys, "declared foreign key") + ".");
    }

    private static Step describe(SetupFacts f) {
        StepId id = StepId.DESCRIBE;
        if (!f.schemaChosen || f.tables == 0) {
            return step(id, StepState.NOT_STARTED, "Scan the connection first.");
        }
        if (Objects.equals(f.describeJobStatus, "RUNNING")) {
            return step(id, StepState.IN_PROGRESS, "Describing tables: " + f.describeProcessed + " of "
                    + f.describeTotal + " done.");
        }
        if (f.described >= f.tables) {
            return step(id, StepState.DONE, "All " + count(f.tables, "table") + " have a description.");
        }
        int missing = f.tables - f.described;
        if (!f.describeAvailable) {
            return step(id, StepState.UNAVAILABLE, "The metadata AI channel is off, so tables cannot be described "
                    + "with AI. " + missing + " of " + count(f.tables, "table") + " have no description.");
        }
        String extra = (Objects.equals(f.describeJobStatus, "FAILED") ? " The last description job failed." : "")
                + (f.otherDescribeJobRunning ? " Another description job is running; start this one when it ends."
                        : "");
        if (f.described == 0) {
            return step(id, StepState.NOT_STARTED, "No table has a description yet. The AI drafts them from the "
                    + "data; describing costs model calls." + extra);
        }
        return step(id, StepState.ATTENTION, missing + " of " + count(f.tables, "table") + " have no description yet."
                + extra);
    }

    private static Step review(SetupFacts f) {
        StepId id = StepId.REVIEW;
        if (!f.schemaChosen || f.described == 0) {
            return step(id, StepState.NOT_STARTED, "Nothing to review yet.");
        }
        int tableDrafts = Math.max(0, f.described - f.reviewed);
        if (tableDrafts > 0 || f.columnDrafts > 0) {
            List<String> parts = new ArrayList<>();
            if (tableDrafts > 0) {
                parts.add(count(tableDrafts, "table description"));
            }
            if (f.columnDrafts > 0) {
                parts.add(count(f.columnDrafts, "column description"));
            }
            return step(id, StepState.ATTENTION, String.join(" and ", parts) + " wait for review.");
        }
        return step(id, StepState.DONE, "Every description is reviewed (" + count(f.reviewed, "table") + ").");
    }

    private static Step relationships(SetupFacts f) {
        StepId id = StepId.RELATIONSHIPS;
        if (!f.schemaChosen || f.tables == 0) {
            return step(id, StepState.NOT_STARTED, "Scan the connection first.");
        }
        if (!f.inScope) {
            return step(id, StepState.UNAVAILABLE, "This schema is outside the graph scope, so joins are not "
                    + "discovered or checked. An administrator can add it to EASYBI_GRAPH_SCOPE_SCHEMAS.");
        }
        if (f.joinCheckRunning) {
            return step(id, StepState.IN_PROGRESS, "Checking joins against the data.");
        }
        if (f.joinsPending > 0 || f.ambiguitiesOpen > 0) {
            List<String> parts = new ArrayList<>();
            if (f.joinsPending > 0) {
                parts.add(count(f.joinsPending, "suggested join") + (f.joinsPending == 1 ? " waits" : " wait")
                        + " for review");
            }
            if (f.ambiguitiesOpen > 0) {
                parts.add(count(f.ambiguitiesOpen, "table pair") + " can be joined in more than one way and "
                        + (f.ambiguitiesOpen == 1 ? "has" : "have") + " no preferred path");
            }
            return step(id, StepState.ATTENTION, String.join("; ", parts) + ".");
        }
        if (f.joinsVerified == 0 && f.tables > 1) {
            return step(id, StepState.NOT_STARTED, "No verified joins yet. Check joins against the data or type one.");
        }
        if (f.joinsVerified == 0) {
            return step(id, StepState.DONE, "One table: nothing to join.");
        }
        int unlinked = Math.max(0, f.tablesWithRows - f.linkedTables);
        return step(id, StepState.DONE, count(f.joinsVerified, "verified join") + "."
                + (unlinked > 0 ? " " + count(unlinked, "table") + " with rows " + (unlinked == 1 ? "has" : "have")
                        + " no verified join." : ""));
    }

    private static Step terms(SetupFacts f) {
        StepId id = StepId.TERMS;
        if (f.termsInReview > 0) {
            return new Step(id, StepState.ATTENTION, count(f.termsInReview, "business term")
                    + (f.termsInReview == 1 ? " waits" : " wait") + " for review.", true);
        }
        if (f.termsApproved > 0 || f.metrics > 0) {
            return new Step(id, StepState.DONE, count(f.termsApproved, "approved term") + " and "
                    + count(f.metrics, "metric") + " on this schema.", true);
        }
        return new Step(id, StepState.NOT_STARTED, "Optional: business terms and metrics teach Ask your "
                + "organisation's words and calculations.", true);
    }

    private static Step ready(SetupFacts f, boolean ready) {
        StepId id = StepId.READY;
        String askOff = f.askAvailable ? "" : " Ask is switched off on this server; reports and dashboards work.";
        if (ready) {
            return step(id, StepState.DONE, "Ready: ask questions, build reports and dashboards." + askOff);
        }
        if (!f.schemaChosen || f.tables == 0) {
            return step(id, StepState.NOT_STARTED, "Finish the steps above to ask questions about this data.");
        }
        return step(id, StepState.NOT_STARTED, "You can already ask questions; answers improve as you finish the "
                + "steps above." + askOff);
    }

    private static Step step(StepId id, StepState state, String message) {
        return new Step(id, state, message, false);
    }

    static String count(long n, String noun) {
        return n + " " + (n == 1 ? noun : noun + "s");
    }
}
