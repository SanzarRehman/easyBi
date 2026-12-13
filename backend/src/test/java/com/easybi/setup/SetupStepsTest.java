package com.easybi.setup;

import com.easybi.setup.SetupSteps.Result;
import com.easybi.setup.SetupSteps.Step;
import com.easybi.setup.SetupSteps.StepId;
import com.easybi.setup.SetupSteps.StepState;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SetupStepsTest {

    /** A tested connection with a scanned, in-scope schema of 10 tables, every step done. */
    private static SetupFacts allDone() {
        return new SetupFacts()
                .connection("ACTIVE", true, false, 10)
                .scan("SUCCEEDED", null)
                .schema(true, 10, 80, 6)
                .descriptions(10, 10, 0)
                .describeJob(true, "SUCCEEDED", 10, 10, false)
                .joins(8, 0, 0, false)
                .linked(10, 10)
                .terms(3, 0, 1)
                .ask(true);
    }

    private static Step step(Result r, StepId id) {
        return r.steps().stream().filter(s -> s.id() == id).findFirst().orElseThrow();
    }

    private static StepState state(SetupFacts f, StepId id) {
        return step(SetupSteps.evaluate(f), id).state();
    }

    @Test
    void everyStepDoneMeansReady() {
        Result r = SetupSteps.evaluate(allDone());
        assertThat(r.steps()).extracting(Step::id).containsExactly(StepId.values());
        assertThat(r.steps()).allMatch(s -> s.state() == StepState.DONE);
        assertThat(r.ready()).isTrue();
        assertThat(r.requiredDone()).isEqualTo(5);
        assertThat(r.requiredTotal()).isEqualTo(5);
        assertThat(r.next()).isEqualTo(StepId.READY);
        assertThat(step(r, StepId.TERMS).optional()).isTrue();
        assertThat(step(r, StepId.SCAN).message()).contains("10 tables").contains("80 columns").contains("6 declared");
        assertThat(step(r, StepId.READY).message()).startsWith("Ready");
    }

    @Test
    void aNewConnectionStartsAtConnectThenScan() {
        SetupFacts fresh = new SetupFacts().connection("ACTIVE", null, false, 0).describeJob(true, null, 0, 0, false);
        Result r = SetupSteps.evaluate(fresh);
        assertThat(step(r, StepId.CONNECT).state()).isEqualTo(StepState.NOT_STARTED);
        assertThat(step(r, StepId.SCAN).state()).isEqualTo(StepState.NOT_STARTED);
        assertThat(step(r, StepId.SCAN).message()).contains("Not scanned yet");
        assertThat(step(r, StepId.DESCRIBE).state()).isEqualTo(StepState.NOT_STARTED);
        assertThat(step(r, StepId.READY).state()).isEqualTo(StepState.NOT_STARTED);
        assertThat(r.next()).isEqualTo(StepId.CONNECT);
        assertThat(r.ready()).isFalse();
        assertThat(r.requiredDone()).isZero();

        fresh.connection("ACTIVE", true, false, 0);
        assertThat(SetupSteps.evaluate(fresh).next()).isEqualTo(StepId.SCAN);
    }

    @Test
    void theConnectStepFollowsStatusAndTests() {
        assertThat(state(allDone().connection("DISABLED", true, false, 10), StepId.CONNECT))
                .isEqualTo(StepState.ATTENTION);
        assertThat(state(allDone().connection("ERROR", true, false, 10), StepId.CONNECT))
                .isEqualTo(StepState.ATTENTION);
        assertThat(state(allDone().connection("ACTIVE", false, false, 10), StepId.CONNECT))
                .isEqualTo(StepState.ATTENTION);
        // Never tested, but a scan read it: it works.
        assertThat(state(allDone().connection("ACTIVE", null, false, 10), StepId.CONNECT)).isEqualTo(StepState.DONE);
        // An import connection exists once created.
        assertThat(state(new SetupFacts().connection("ACTIVE", null, true, 0), StepId.CONNECT))
                .isEqualTo(StepState.DONE);
    }

    @Test
    void theScanStepShowsRunningFailedImportsAndEmptySchemas() {
        assertThat(state(allDone().scan("RUNNING", null), StepId.SCAN)).isEqualTo(StepState.IN_PROGRESS);
        Result failed = SetupSteps.evaluate(allDone().scan("FAILED", "timeout"));
        assertThat(step(failed, StepId.SCAN).state()).isEqualTo(StepState.ATTENTION);
        assertThat(step(failed, StepId.SCAN).message()).contains("timeout");
        assertThat(failed.next()).isEqualTo(StepId.SCAN);

        SetupFacts imported = new SetupFacts().connection("ACTIVE", null, true, 0);
        assertThat(step(SetupSteps.evaluate(imported), StepId.SCAN).message()).contains("No data imported");

        SetupFacts empty = allDone().schema(true, 0, 0, 0).descriptions(0, 0, 0).joins(0, 0, 0, false);
        Result r = SetupSteps.evaluate(empty);
        assertThat(step(r, StepId.SCAN).state()).isEqualTo(StepState.ATTENTION);
        assertThat(step(r, StepId.SCAN).message()).contains("no tables");
        assertThat(step(r, StepId.DESCRIBE).state()).isEqualTo(StepState.NOT_STARTED);
        assertThat(step(r, StepId.RELATIONSHIPS).state()).isEqualTo(StepState.NOT_STARTED);
        assertThat(step(r, StepId.READY).state()).isEqualTo(StepState.NOT_STARTED);

        SetupFacts noSchema = new SetupFacts().connection("ACTIVE", true, false, 10).scan("SUCCEEDED", null);
        assertThat(state(noSchema, StepId.SCAN)).isEqualTo(StepState.DONE);
        assertThat(state(noSchema, StepId.REVIEW)).isEqualTo(StepState.NOT_STARTED);
    }

    @Test
    void theDescribeStep() {
        SetupFacts none = allDone().descriptions(0, 0, 0);
        assertThat(state(none, StepId.DESCRIBE)).isEqualTo(StepState.NOT_STARTED);
        assertThat(state(none, StepId.REVIEW)).isEqualTo(StepState.NOT_STARTED);

        SetupFacts some = allDone().descriptions(4, 4, 0);
        Result r = SetupSteps.evaluate(some);
        assertThat(step(r, StepId.DESCRIBE).state()).isEqualTo(StepState.ATTENTION);
        assertThat(step(r, StepId.DESCRIBE).message()).contains("6 of 10 tables have no description");
        assertThat(r.next()).isEqualTo(StepId.DESCRIBE);

        SetupFacts running = allDone().descriptions(4, 4, 0).describeJob(true, "RUNNING", 3, 6, false);
        Result run = SetupSteps.evaluate(running);
        assertThat(step(run, StepId.DESCRIBE).state()).isEqualTo(StepState.IN_PROGRESS);
        assertThat(step(run, StepId.DESCRIBE).message()).contains("3 of 6");

        SetupFacts off = allDone().descriptions(4, 4, 0).describeJob(false, null, 0, 0, false);
        Result unavailable = SetupSteps.evaluate(off);
        assertThat(step(unavailable, StepId.DESCRIBE).state()).isEqualTo(StepState.UNAVAILABLE);
        assertThat(step(unavailable, StepId.DESCRIBE).message()).contains("metadata AI channel is off");
        assertThat(unavailable.next()).isEqualTo(StepId.DESCRIBE);
        assertThat(unavailable.ready()).isFalse();

        // Fully described (database comments) needs no AI.
        assertThat(state(allDone().describeJob(false, null, 0, 0, false), StepId.DESCRIBE))
                .isEqualTo(StepState.DONE);

        assertThat(step(SetupSteps.evaluate(allDone().descriptions(4, 4, 0).describeJob(true, "FAILED", 1, 6, true)),
                StepId.DESCRIBE).message()).contains("last description job failed").contains("Another");
    }

    @Test
    void theReviewStepCountsDraftsOfTablesAndColumns() {
        Result tables = SetupSteps.evaluate(allDone().descriptions(10, 7, 0));
        assertThat(step(tables, StepId.REVIEW).state()).isEqualTo(StepState.ATTENTION);
        assertThat(step(tables, StepId.REVIEW).message()).contains("3 table descriptions");
        assertThat(tables.next()).isEqualTo(StepId.REVIEW);

        Result columns = SetupSteps.evaluate(allDone().descriptions(10, 10, 12));
        assertThat(step(columns, StepId.REVIEW).state()).isEqualTo(StepState.ATTENTION);
        assertThat(step(columns, StepId.REVIEW).message()).contains("12 column descriptions");

        assertThat(step(SetupSteps.evaluate(allDone().descriptions(10, 9, 1)), StepId.REVIEW).message())
                .contains("1 table description and 1 column description wait");
    }

    @Test
    void theRelationshipsStep() {
        Result pending = SetupSteps.evaluate(allDone().joins(8, 3, 0, false));
        assertThat(step(pending, StepId.RELATIONSHIPS).state()).isEqualTo(StepState.ATTENTION);
        assertThat(step(pending, StepId.RELATIONSHIPS).message()).contains("3 suggested joins");

        Result ambiguous = SetupSteps.evaluate(allDone().joins(8, 0, 2, false));
        assertThat(step(ambiguous, StepId.RELATIONSHIPS).state()).isEqualTo(StepState.ATTENTION);
        assertThat(step(ambiguous, StepId.RELATIONSHIPS).message()).contains("2 table pairs");
        assertThat(ambiguous.ready()).isFalse();

        assertThat(state(allDone().joins(0, 0, 0, false), StepId.RELATIONSHIPS)).isEqualTo(StepState.NOT_STARTED);
        assertThat(state(allDone().schema(true, 1, 4, 0).descriptions(1, 1, 0).joins(0, 0, 0, false),
                StepId.RELATIONSHIPS)).isEqualTo(StepState.DONE);
        assertThat(state(allDone().joins(8, 3, 0, true), StepId.RELATIONSHIPS)).isEqualTo(StepState.IN_PROGRESS);
        assertThat(step(SetupSteps.evaluate(allDone().linked(10, 7)), StepId.RELATIONSHIPS).message())
                .contains("3 tables with rows have no verified join");

        Result outOfScope = SetupSteps.evaluate(allDone().schema(false, 10, 80, 6).joins(0, 0, 0, false));
        assertThat(step(outOfScope, StepId.RELATIONSHIPS).state()).isEqualTo(StepState.UNAVAILABLE);
        assertThat(step(outOfScope, StepId.RELATIONSHIPS).message()).contains("EASYBI_GRAPH_SCOPE_SCHEMAS");
        assertThat(outOfScope.requiredTotal()).isEqualTo(4);
        assertThat(outOfScope.ready()).as("a step that cannot apply does not block").isTrue();
    }

    @Test
    void businessTermsAreOptional() {
        Result none = SetupSteps.evaluate(allDone().terms(0, 0, 0));
        assertThat(step(none, StepId.TERMS).state()).isEqualTo(StepState.NOT_STARTED);
        assertThat(step(none, StepId.TERMS).message()).startsWith("Optional");
        assertThat(none.ready()).isTrue();
        assertThat(none.next()).isEqualTo(StepId.READY);

        Result inReview = SetupSteps.evaluate(allDone().terms(1, 2, 0));
        assertThat(step(inReview, StepId.TERMS).state()).isEqualTo(StepState.ATTENTION);
        assertThat(inReview.next()).isEqualTo(StepId.TERMS);
        assertThat(step(SetupSteps.evaluate(allDone().terms(0, 0, 1)), StepId.TERMS).state())
                .isEqualTo(StepState.DONE);
    }

    @Test
    void readyExplainsWhatIsMissing() {
        Result partly = SetupSteps.evaluate(allDone().descriptions(10, 5, 0));
        assertThat(step(partly, StepId.READY).state()).isEqualTo(StepState.NOT_STARTED);
        assertThat(step(partly, StepId.READY).message()).contains("answers improve");
        assertThat(partly.requiredDone()).isEqualTo(4);

        Result askOff = SetupSteps.evaluate(allDone().ask(false));
        assertThat(step(askOff, StepId.READY).state()).isEqualTo(StepState.DONE);
        assertThat(step(askOff, StepId.READY).message()).contains("Ask is switched off");
    }
}
