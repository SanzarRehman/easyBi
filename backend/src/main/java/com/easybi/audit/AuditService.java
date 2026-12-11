package com.easybi.audit;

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

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void record(String actor, String action, String objectType, Object objectId, Outcome outcome,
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
