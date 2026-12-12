package com.easybi.knowledge;

import com.easybi.ai.describe.DescriptionApi.JobMode;
import com.easybi.ai.describe.DescriptionApi.JobRequest;
import com.easybi.ai.describe.DescriptionJobService;
import com.easybi.audit.AuditService;
import com.easybi.common.ApiException;
import com.easybi.identity.AppUser;
import com.easybi.knowledge.KnowledgeApi.JoinCheckView;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The changes the upkeep found, and preparing a schema: describing the tables that have no description yet
 * (profiling them first) with the metadata AI, and checking its joins against the data. It is the same step for a
 * table that appeared in a scan and for a whole new business area (a new schema): one click, by an admin, because
 * describing costs model calls. A step that cannot start (the AI is off, a job is running) is reported, not fatal.
 */
@Service
public class KnowledgePrepare {

    public record ChangeView(long id, long schemaId, String schema, long scanJobId, int newTables, int changedTables,
                             int removedTables, int affectedTerms, JsonNode details, String status,
                             Long descriptionJobId, Long joinCheckId, String preparedBy, OffsetDateTime preparedAt,
                             String handledBy, OffsetDateTime handledAt, OffsetDateTime detectedAt) {
    }

    /** {@code describe} and {@code checkJoins} default to true; {@code tokenBudget} caps the description job. */
    public record PrepareRequest(Boolean describe, Boolean checkJoins, Long tokenBudget) {
    }

    /** What started; {@code notes} says what did not and why. */
    public record PrepareResult(long schemaId, Long descriptionJobId, Long joinCheckId, int tablesToDescribe,
                                List<String> notes) {
    }

    private final JdbcClient jdbc;
    private final DescriptionJobService descriptions;
    private final JoinCheckService joinChecks;
    private final AuditService audit;
    private final JsonMapper json;

    public KnowledgePrepare(JdbcClient jdbc, DescriptionJobService descriptions, JoinCheckService joinChecks,
                            AuditService audit, JsonMapper json) {
        this.jdbc = jdbc;
        this.descriptions = descriptions;
        this.joinChecks = joinChecks;
        this.audit = audit;
        this.json = json;
    }

    public List<ChangeView> changes(Long schemaId, String status, int limit) {
        return jdbc.sql(SELECT + """
                         where (cast(:s as bigint) is null or c.schema_id = :s)
                           and (cast(:status as varchar) is null or c.status = :status)
                        order by c.id desc limit :limit""".indent(1))
                .param("s", schemaId).param("status", status).param("limit", Math.max(1, Math.min(limit, 200)))
                .query(this::view).list();
    }

    public ChangeView change(long id) {
        return jdbc.sql(SELECT + " where c.id = :id").param("id", id).query(this::view).optional()
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Change not found"));
    }

    public ChangeView handled(AppUser user, long id) {
        ChangeView change = change(id);
        jdbc.sql("""
                        update knowledge_change set status = 'HANDLED', handled_by = ?, handled_at = now()
                        where id = ? and status = 'OPEN'""")
                .params(user.username(), id).update();
        audit.record(user.username(), "KNOWLEDGE_CHANGE_HANDLED", "SCHEMA", change.schemaId(), Map.of("change", id));
        return change(id);
    }

    public PrepareResult prepare(AppUser user, long schemaId, PrepareRequest request) {
        String schema = jdbc.sql("select name from bi_schema where id = ? and status = 'ACTIVE'").param(schemaId)
                .query(String.class).optional()
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Schema not found"));
        boolean describe = request == null || request.describe() == null || request.describe();
        boolean checkJoins = request == null || request.checkJoins() == null || request.checkJoins();
        if (!describe && !checkJoins) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Choose what to prepare");
        }
        int toDescribe = jdbc.sql("""
                        select count(*) from bi_table where schema_id = ? and status = 'ACTIVE'
                        and ai_status = 'NONE'""")
                .param(schemaId).query(Integer.class).single();
        List<String> notes = new ArrayList<>();
        Long jobId = null;
        if (describe && toDescribe == 0) {
            notes.add("Every table of " + schema + " has a description already");
        } else if (describe) {
            try {
                jobId = descriptions.start(user, new JobRequest(schemaId, false, JobMode.MISSING, true,
                        request == null ? null : request.tokenBudget()));
            } catch (ApiException e) {
                notes.add("Descriptions: " + e.getMessage());
            }
        }
        Long checkId = null;
        if (checkJoins) {
            try {
                JoinCheckView check = joinChecks.start(user, schemaId);
                checkId = check.id();
            } catch (ApiException e) {
                notes.add("Joins: " + e.getMessage());
            }
        }
        if (jobId != null || checkId != null) {
            jdbc.sql("""
                            update knowledge_change set description_job_id = coalesce(?, description_job_id),
                                   join_check_id = coalesce(?, join_check_id), prepared_by = ?, prepared_at = now()
                            where schema_id = ? and status = 'OPEN'""")
                    .params(jobId, checkId, user.username(), schemaId).update();
        }
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("descriptionJob", jobId == null ? "NONE" : jobId);
        details.put("joinCheck", checkId == null ? "NONE" : checkId);
        details.put("tablesToDescribe", toDescribe);
        audit.record(user.username(), "KNOWLEDGE_SCHEMA_PREPARED", "SCHEMA", schemaId, details);
        return new PrepareResult(schemaId, jobId, checkId, describe ? toDescribe : 0, notes);
    }

    private static final String SELECT = """
            select c.*, c.details::text as details_text, s.name as schema_name
            from knowledge_change c join bi_schema s on s.id = c.schema_id""";

    private ChangeView view(ResultSet rs, int i) throws SQLException {
        return new ChangeView(rs.getLong("id"), rs.getLong("schema_id"), rs.getString("schema_name"),
                rs.getLong("scan_job_id"), rs.getInt("new_tables"), rs.getInt("changed_tables"),
                rs.getInt("removed_tables"), rs.getInt("affected_terms"), json.readTree(rs.getString("details_text")),
                rs.getString("status"), (Long) rs.getObject("description_job_id"),
                (Long) rs.getObject("join_check_id"), rs.getString("prepared_by"),
                rs.getObject("prepared_at", OffsetDateTime.class), rs.getString("handled_by"),
                rs.getObject("handled_at", OffsetDateTime.class), rs.getObject("detected_at", OffsetDateTime.class));
    }
}
