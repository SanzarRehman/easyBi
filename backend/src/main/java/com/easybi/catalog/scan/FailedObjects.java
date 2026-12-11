package com.easybi.catalog.scan;

import com.easybi.catalog.scan.SourceSnapshot.IssueObjectType;
import com.easybi.catalog.scan.SourceSnapshot.IssueStage;
import com.easybi.catalog.scan.SourceSnapshot.ObjectIssue;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Objects a scan, or a step after it, could list but not read completely (META-15). One row per object and stage;
 * a later scan that reads the object marks the row RESOLVED. Rows are never deleted, so the history stays visible.
 */
@Component
public class FailedObjects {

    /** Stages the metadata scan itself decides; VIEW_LINEAGE is decided by the lineage step. */
    static final Set<IssueStage> SCAN_STAGES = Set.of(IssueStage.SCHEMA_ACCESS, IssueStage.PRIVILEGES,
            IssueStage.VIEW_DEFINITION, IssueStage.COLUMNS);

    public enum Status { FAILED, RESOLVED }

    /** {@code connectionId} is null when the connection has been deleted since. */
    public record FailedObject(long id, String connectionKey, Long connectionId, String canonicalId,
                               IssueObjectType objectType, String schema, String name, IssueStage stage, String reason,
                               Status status, int attempts, Long lastFailedScanId, OffsetDateTime firstFailedAt,
                               OffsetDateTime lastFailedAt, OffsetDateTime resolvedAt) {
    }

    private final JdbcClient jdbc;

    public FailedObjects(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public static String canonicalId(String sourceId, ObjectIssue issue) {
        return issue.name() == null ? CanonicalIds.schema(sourceId, issue.schema())
                : CanonicalIds.table(sourceId, issue.schema(), issue.name());
    }

    /**
     * Records the issues of one scan and resolves earlier failures of the same stages that are gone.
     *
     * @param stages    the stages this run decided (others are left as they are)
     * @param retried   when not null, only failures of these canonical ids may be resolved (a retry); null: any
     *                  failure of the connection (a complete scan)
     */
    @Transactional
    public void record(String sourceId, long scanJobId, List<ObjectIssue> issues, Set<IssueStage> stages,
                       Collection<String> retried) {
        Set<String> current = new HashSet<>();
        for (ObjectIssue issue : issues) {
            if (!stages.contains(issue.stage())) {
                continue;
            }
            String canonicalId = canonicalId(sourceId, issue);
            if (!current.add(canonicalId + "\u0000" + issue.stage())) {
                continue;
            }
            jdbc.sql("""
                            insert into bi_scan_failed_object (source_id, canonical_id, object_type, schema_name,
                                                               object_name, stage, reason, first_failed_scan,
                                                               last_failed_scan)
                            values (?, ?, ?, ?, ?, ?, ?, ?, ?)
                            on conflict (canonical_id, stage) do update set
                                reason = excluded.reason, object_type = excluded.object_type,
                                last_failed_scan = excluded.last_failed_scan, last_failed_at = now(),
                                attempts = bi_scan_failed_object.attempts + 1,
                                first_failed_scan = case when bi_scan_failed_object.status = 'RESOLVED'
                                    then excluded.first_failed_scan else bi_scan_failed_object.first_failed_scan end,
                                first_failed_at = case when bi_scan_failed_object.status = 'RESOLVED'
                                    then now() else bi_scan_failed_object.first_failed_at end,
                                status = 'FAILED', resolved_scan = null, resolved_at = null""")
                    .params(sourceId, canonicalId, issue.objectType().name(), issue.schema(), issue.name(),
                            issue.stage().name(), truncate(issue.reason()), scanJobId, scanJobId)
                    .update();
        }
        List<FailedObject> open = list(sourceId, Status.FAILED);
        for (FailedObject failed : open) {
            boolean decided = stages.contains(failed.stage());
            boolean inRun = retried == null || retried.contains(failed.canonicalId());
            if (decided && inRun && !current.contains(failed.canonicalId() + "\u0000" + failed.stage())) {
                jdbc.sql("""
                                update bi_scan_failed_object set status = 'RESOLVED', resolved_scan = ?,
                                       resolved_at = now()
                                where id = ?""")
                        .params(scanJobId, failed.id()).update();
            }
        }
    }

    /** Failed objects, newest failure first; null arguments mean "any". */
    public List<FailedObject> list(String sourceId, Status status) {
        return jdbc.sql("""
                        select f.*, c.id as connection_id from bi_scan_failed_object f
                        left join data_connection c on c.key = f.source_id
                        where (cast(:source as varchar) is null or f.source_id = :source)
                          and (cast(:status as varchar) is null or f.status = :status)
                        order by f.last_failed_at desc, f.id desc limit 5000""")
                .param("source", sourceId).param("status", status == null ? null : status.name())
                .query((rs, i) -> new FailedObject(rs.getLong("id"), rs.getString("source_id"),
                        rs.getObject("connection_id", Long.class), rs.getString("canonical_id"),
                        IssueObjectType.valueOf(rs.getString("object_type")),
                        rs.getString("schema_name"), rs.getString("object_name"),
                        IssueStage.valueOf(rs.getString("stage")), rs.getString("reason"),
                        Status.valueOf(rs.getString("status")), rs.getInt("attempts"),
                        rs.getObject("last_failed_scan", Long.class),
                        rs.getObject("first_failed_at", OffsetDateTime.class),
                        rs.getObject("last_failed_at", OffsetDateTime.class),
                        rs.getObject("resolved_at", OffsetDateTime.class)))
                .list();
    }

    private static String truncate(String reason) {
        String value = reason == null ? "Unknown error" : reason;
        return value.length() <= 1000 ? value : value.substring(0, 1000);
    }
}
