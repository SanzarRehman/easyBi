package com.easybi.audit;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * Append-only audit trail (IAM-10, section 4.18). Writes in its own transaction so a failed business operation
 * is still recorded, and an audit failure never hides the original error.
 */
@Service
public class AuditService {

    private static final Logger log = LoggerFactory.getLogger(AuditService.class);

    private final JdbcClient jdbc;
    private final JsonMapper json;

    public AuditService(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    public enum Outcome { SUCCESS, FAILURE, DENIED }

    private record Pending(String actor, String action, String objectType, Object objectId, Outcome outcome,
                           Map<String, ?> details) {
    }

    /** Events held back on this thread while a deferral is open (metadata imports, see {@link #defer()}). */
    private static final ThreadLocal<List<Pending>> DEFERRED = new ThreadLocal<>();

    /**
     * Holds back the events this thread records until {@link #flushDeferred()} writes them or
     * {@link #discardDeferred()} drops them. Metadata imports run their rows inside one transaction that a dry run
     * (or a failed apply) rolls back; their events are only written once the changes are committed.
     */
    public void defer() {
        DEFERRED.set(new ArrayList<>());
    }

    /** Ends the deferral and writes the held-back events, each in its own transaction. Returns how many. */
    public int flushDeferred() {
        List<Pending> pending = DEFERRED.get();
        DEFERRED.remove();
        if (pending == null) {
            return 0;
        }
        for (Pending p : pending) {
            write(p.actor(), p.action(), p.objectType(), p.objectId(), p.outcome(), p.details());
        }
        return pending.size();
    }

    /** Ends the deferral and drops the held-back events (their changes were rolled back). */
    public void discardDeferred() {
        DEFERRED.remove();
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void record(String actor, String action, String objectType, Object objectId, Outcome outcome,
                       Map<String, ?> details) {
        List<Pending> pending = DEFERRED.get();
        if (pending != null) {
            pending.add(new Pending(actor, action, objectType, objectId, outcome,
                    details == null ? null : new java.util.LinkedHashMap<>(details)));
            return;
        }
        write(actor, action, objectType, objectId, outcome, details);
    }

    private void write(String actor, String action, String objectType, Object objectId, Outcome outcome,
                       Map<String, ?> details) {
        try {
            jdbc.sql("""
                            insert into audit_event (actor, action, object_type, object_id, outcome, details)
                            values (?, ?, ?, ?, ?, cast(? as jsonb))""")
                    .params(actor, action, objectType, objectId == null ? null : objectId.toString(), outcome.name(),
                            details == null || details.isEmpty() ? null : json.writeValueAsString(details))
                    .update();
        } catch (RuntimeException e) {
            log.error("Could not write audit event {} by {} on {}:{}", action, actor, objectType, objectId, e);
        }
    }

    public void record(String actor, String action, String objectType, Object objectId, Map<String, ?> details) {
        record(actor, action, objectType, objectId, Outcome.SUCCESS, details);
    }
}
