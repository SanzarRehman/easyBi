package com.easybi.query;

import com.easybi.identity.AppUser;
import java.time.OffsetDateTime;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Query execution history: who ran what (by definition hash), how long it took and how it ended. */
@Service
public class QueryHistoryService {

    private static final Logger log = LoggerFactory.getLogger(QueryHistoryService.class);
    static final int MAX_LIST = 500;

    public enum Status { SUCCESS, NO_ROWS, DENIED, FAILED }

    public record Entry(long id, OffsetDateTime executedAt, String username, Long datasetId, Long reportId,
                       Long dashboardId, String definitionHash, Status status, Integer rowCount, Long elapsedMillis,
                       String errorMessage) {
    }

    public record Execution(AppUser user, Long datasetId, Long reportId, Long dashboardId, String definitionHash,
                            Status status, Integer rowCount, Long elapsedMillis, String errorMessage) {
    }

    private final JdbcClient jdbc;

    public QueryHistoryService(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Never fails the query it records. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void record(Execution e) {
        try {
            jdbc.sql("""
                            insert into bi_query_history (user_id, username, dataset_id, report_id, dashboard_id,
                                                          definition_hash, status, row_count, elapsed_millis,
                                                          error_message)
                            values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
                    .params(e.user().id(), e.user().username(), e.datasetId(), e.reportId(), e.dashboardId(),
                            e.definitionHash(), e.status().name(), e.rowCount(), e.elapsedMillis(),
                            e.errorMessage() == null ? null : e.errorMessage().substring(0,
                                    Math.min(1000, e.errorMessage().length())))
                    .update();
        } catch (RuntimeException ex) {
            log.error("Could not record query history for {}", e.user().username(), ex);
        }
    }

    public List<Entry> forUser(AppUser user, Long datasetId, int limit) {
        return jdbc.sql("""
                        select id, executed_at, username, dataset_id, report_id, dashboard_id, definition_hash, status,
                               row_count, elapsed_millis, error_message
                        from bi_query_history
                        where user_id = :userId and (cast(:datasetId as bigint) is null or dataset_id = :datasetId)
                        order by executed_at desc, id desc limit :limit""")
                .param("userId", user.id()).param("datasetId", datasetId)
                .param("limit", Math.clamp(limit, 1, MAX_LIST))
                .query((rs, i) -> new Entry(rs.getLong("id"), rs.getObject("executed_at", OffsetDateTime.class),
                        rs.getString("username"), rs.getObject("dataset_id", Long.class),
                        rs.getObject("report_id", Long.class), rs.getObject("dashboard_id", Long.class),
                        rs.getString("definition_hash"), Status.valueOf(rs.getString("status")),
                        rs.getObject("row_count", Integer.class), rs.getObject("elapsed_millis", Long.class),
                        rs.getString("error_message")))
                .list();
    }
}
