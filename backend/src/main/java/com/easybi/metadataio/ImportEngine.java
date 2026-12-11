package com.easybi.metadataio;

import com.easybi.audit.AuditService;
import com.easybi.common.ApiException;
import com.easybi.identity.AppUser;
import com.easybi.metadataio.ImportApi.Artifact;
import com.easybi.metadataio.ImportApi.Counts;
import com.easybi.metadataio.ImportApi.Format;
import com.easybi.metadataio.ImportApi.ImportJob;
import com.easybi.metadataio.ImportApi.Mode;
import com.easybi.metadataio.ImportApi.PlanRow;
import com.easybi.metadataio.ImportApi.Status;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.OffsetDateTime;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Runs an import the same way for every artifact. The rows are carried out for real inside one transaction, each in
 * a savepoint, so a dry run sees exactly what an apply would do (later rows see earlier ones, every service check
 * runs). Then:
 * <ul>
 *   <li>DRY_RUN: the transaction is rolled back; the plan is kept.</li>
 *   <li>APPLY: committed when no row is a CONFLICT or an ERROR, or when {@code skipErrors} is set (those rows were
 *   rolled back to their savepoints); otherwise rolled back and the job FAILED.</li>
 * </ul>
 * Audit events of the rows are held back and written only when the changes are committed; every attempt is recorded
 * in the import history and audited as {@code METADATA_IMPORT} with its counts.
 */
@Service
public class ImportEngine {

    private static final Logger log = LoggerFactory.getLogger(ImportEngine.class);

    /** The file of an import, already read into memory (it is bounded by easybi.metadata.max-import-mb). */
    public record Upload(String fileName, byte[] bytes, Format format) {
    }

    /** The artifact-specific part: reads the file and carries out its rows. */
    @FunctionalInterface
    public interface Body {
        void run(ImportRun run);
    }

    private final TransactionTemplate outer;
    private final TransactionTemplate nested;
    private final ImportJobRepository jobs;
    private final AuditService audit;

    public ImportEngine(PlatformTransactionManager transactions, ImportJobRepository jobs, AuditService audit) {
        this.outer = new TransactionTemplate(transactions);
        this.nested = new TransactionTemplate(transactions);
        this.nested.setPropagationBehavior(TransactionDefinition.PROPAGATION_NESTED);
        this.jobs = jobs;
        this.audit = audit;
    }

    private record Result(List<PlanRow> rows, boolean commit) {
    }

    public ImportJob run(AppUser user, Artifact artifact, Upload upload, Mode mode, boolean skipErrors,
                         Map<String, Object> options, Body body) {
        OffsetDateTime started = OffsetDateTime.now();
        Map<String, Object> allOptions = new LinkedHashMap<>(options);
        allOptions.put("skipErrors", skipErrors);
        String sha = sha256(upload.bytes());
        Result result;
        audit.defer();
        try {
            result = outer.execute(status -> {
                ImportRun run = new ImportRun(nested);
                body.run(run);
                List<PlanRow> rows = run.rows();
                boolean commit = mode == Mode.APPLY && (skipErrors || Counts.of(rows).clean());
                if (!commit) {
                    status.setRollbackOnly();
                }
                return new Result(rows, commit);
            });
        } catch (ApiException e) {
            audit.discardDeferred();
            ImportJob job = jobs.insert(new ImportJob(0, artifact, upload.format(), mode, Status.FAILED, false,
                    upload.fileName(), upload.bytes().length, sha, allOptions, Counts.of(List.of()), e.getMessage(),
                    user.username(), started, OffsetDateTime.now(), List.of()), user.id());
            auditJob(user, job);
            throw e;
        } catch (RuntimeException e) {
            audit.discardDeferred();
            log.error("Metadata import of {} by {} failed", artifact, user.username(), e);
            ImportJob job = jobs.insert(new ImportJob(0, artifact, upload.format(), mode, Status.FAILED, false,
                    upload.fileName(), upload.bytes().length, sha, allOptions, Counts.of(List.of()),
                    "The import failed unexpectedly; nothing was changed. The error has been logged.",
                    user.username(), started, OffsetDateTime.now(), List.of()), user.id());
            auditJob(user, job);
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, job.error());
        }
        if (result.commit()) {
            audit.flushDeferred();
        } else {
            audit.discardDeferred();
        }
        Counts counts = Counts.of(result.rows());
        String error = null;
        Status status = Status.SUCCEEDED;
        if (mode == Mode.APPLY && !result.commit()) {
            status = Status.FAILED;
            error = (counts.conflict() + counts.error()) + " row(s) have conflicts or errors, so nothing was changed. "
                    + "Fix them, or apply with skipErrors=true to apply the other rows.";
        }
        ImportJob job = jobs.insert(new ImportJob(0, artifact, upload.format(), mode, status, result.commit(),
                upload.fileName(), upload.bytes().length, sha, allOptions, counts, error, user.username(), started,
                OffsetDateTime.now(), result.rows()), user.id());
        auditJob(user, job);
        return job;
    }

    private void auditJob(AppUser user, ImportJob job) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("jobId", job.id());
        details.put("artifact", job.artifact().name());
        details.put("format", job.format().name());
        details.put("mode", job.mode().name());
        details.put("status", job.status().name());
        details.put("applied", job.applied());
        details.put("file", job.fileName() == null ? "" : job.fileName());
        details.put("counts", job.counts());
        audit.record(user.username(), "METADATA_IMPORT", "METADATA_IMPORT", job.id(),
                job.status() == Status.FAILED ? AuditService.Outcome.FAILURE : AuditService.Outcome.SUCCESS,
                details);
    }

    static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
