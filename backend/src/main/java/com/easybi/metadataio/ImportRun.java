package com.easybi.metadataio;

import com.easybi.common.ApiException;
import com.easybi.metadataio.ImportApi.Action;
import com.easybi.metadataio.ImportApi.PlanRow;
import java.util.ArrayList;
import java.util.List;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The rows of one import as they are carried out. Each row runs in its own savepoint inside the import's
 * transaction: a row that fails is rolled back alone and recorded as CONFLICT (409 problems) or ERROR (other
 * user-facing problems), and later rows still see the effects of earlier ones. Anything unexpected ends the import.
 */
public final class ImportRun {

    /** The work of one row: compares with what exists, writes only when something differs. */
    @FunctionalInterface
    public interface Step {
        Outcome apply();
    }

    /** What a row did. */
    public record Outcome(Action action, List<String> changes, String reason) {
        public static Outcome created() {
            return new Outcome(Action.CREATE, List.of(), null);
        }

        public static Outcome updated(List<String> changes) {
            return new Outcome(Action.UPDATE, changes, null);
        }

        public static Outcome unchanged() {
            return new Outcome(Action.UNCHANGED, List.of(), null);
        }

        /** CREATE when {@code created}, else UPDATE with {@code changes}, or UNCHANGED when there are none. */
        public static Outcome of(boolean created, List<String> changes) {
            if (created) {
                return created();
            }
            return changes.isEmpty() ? unchanged() : updated(changes);
        }

        public Outcome withReason(String text) {
            return new Outcome(action, changes, text);
        }
    }

    private final TransactionTemplate savepoints;
    private final List<PlanRow> rows = new ArrayList<>();

    ImportRun(TransactionTemplate savepoints) {
        this.savepoints = savepoints;
    }

    /** Runs one row in a savepoint and records its outcome. */
    public PlanRow step(String sheet, int row, String objectType, String ref, Step step) {
        Outcome outcome = savepoints.execute(status -> {
            try {
                return step.apply();
            } catch (ApiException e) {
                status.setRollbackOnly();
                return new Outcome(e.status() == HttpStatus.CONFLICT ? Action.CONFLICT : Action.ERROR, List.of(),
                        e.getMessage());
            } catch (DataIntegrityViolationException e) {
                status.setRollbackOnly();
                return new Outcome(Action.CONFLICT, List.of(), "The row clashes with existing data");
            }
        });
        return record(sheet, row, objectType, ref, outcome);
    }

    /**
     * Tries an optional part of a row (such as publishing) in its own savepoint: if it fails, only that part is
     * undone and the exception is returned instead of thrown, so the rest of the row still counts.
     */
    public java.util.Optional<RuntimeException> attempt(Runnable action) {
        try {
            savepoints.executeWithoutResult(status -> action.run());
            return java.util.Optional.empty();
        } catch (RuntimeException e) {
            return java.util.Optional.of(e);
        }
    }

    /** Records a row that is not carried out (it could not be read, or refers to a row that failed). */
    public PlanRow reject(String sheet, int row, String objectType, String ref, Action action, String reason) {
        return record(sheet, row, objectType, ref, new Outcome(action, List.of(), reason));
    }

    private PlanRow record(String sheet, int row, String objectType, String ref, Outcome outcome) {
        PlanRow planned = new PlanRow(sheet, row, objectType, ref, outcome.action(), outcome.reason(),
                outcome.changes());
        rows.add(planned);
        return planned;
    }

    public List<PlanRow> rows() {
        return List.copyOf(rows);
    }

    /** Whether the row was carried out (or would be): CREATE, UPDATE or UNCHANGED. */
    public static boolean ok(PlanRow row) {
        return row.action() != Action.CONFLICT && row.action() != Action.ERROR;
    }
}
