package com.easybi.report;

import com.easybi.identity.AppUser;
import com.easybi.identity.Role;
import com.easybi.query.QueryDefinition;
import com.easybi.report.ReportApi.ReportSummary;
import com.easybi.report.ReportApi.VersionSummary;
import com.easybi.report.ReportApi.VersionView;
import com.easybi.report.ReportApi.VisualSpec;
import com.easybi.report.ReportApi.VisualType;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

/** Storage of reports and their numbered versions. */
@Repository
public class ReportRepository {

    /** The report row with its version pointers and who did what when. */
    public record ReportRow(long id, long workspaceId, String name, long latestVersionId, Long publishedVersionId,
                            int latestVersionNo, Integer publishedVersionNo, String createdBy,
                            OffsetDateTime createdAt, String updatedBy, OffsetDateTime updatedAt, String publishedBy,
                            OffsetDateTime publishedAt, String key) {
    }

    private final JdbcClient jdbc;
    private final JsonMapper json;

    public ReportRepository(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    public Optional<ReportRow> find(long id) {
        return jdbc.sql("""
                        select r.id, r.key, r.workspace_id, r.name, r.latest_version_id, r.published_version_id,
                               lv.version_no as latest_no, pv.version_no as published_no, cu.username as created_by,
                               r.created_at, uu.username as updated_by, r.updated_at, pu.username as published_by,
                               r.published_at
                        from bi_report r
                        join bi_report_version lv on lv.id = r.latest_version_id
                        left join bi_report_version pv on pv.id = r.published_version_id
                        join app_user cu on cu.id = r.created_by
                        join app_user uu on uu.id = r.updated_by
                        left join app_user pu on pu.id = r.published_by
                        where r.id = ?""")
                .param(id)
                .query((rs, i) -> new ReportRow(rs.getLong("id"), rs.getLong("workspace_id"), rs.getString("name"),
                        rs.getLong("latest_version_id"), rs.getObject("published_version_id", Long.class),
                        rs.getInt("latest_no"), rs.getObject("published_no", Integer.class),
                        rs.getString("created_by"), rs.getObject("created_at", OffsetDateTime.class),
                        rs.getString("updated_by"), rs.getObject("updated_at", OffsetDateTime.class),
                        rs.getString("published_by"), rs.getObject("published_at", OffsetDateTime.class),
                        rs.getString("key")))
                .optional();
    }

    /** Serializes concurrent saves of one report, so version numbers never collide. */
    public void lock(long id) {
        jdbc.sql("select id from bi_report where id = ? for update").param(id).query(Long.class).optional();
    }

    public long insertReport(long workspaceId, String name, String description, long userId) {
        return jdbc.sql("""
                        insert into bi_report (workspace_id, name, description, created_by, updated_by)
                        values (?, ?, ?, ?, ?) returning id""")
                .params(workspaceId, name, description, userId, userId).query(Long.class).single();
    }

    /** Adds the next version and makes it the report's latest. */
    public long addVersion(long reportId, String name, String description, long datasetId, VisualSpec visual,
                           QueryDefinition query, String note, long userId) {
        long versionId = jdbc.sql("""
                        insert into bi_report_version (report_id, version_no, name, description, dataset_id, visual,
                                                       query, note, created_by)
                        values (?, (select coalesce(max(version_no), 0) + 1 from bi_report_version where report_id = ?),
                                ?, ?, ?, cast(? as jsonb), cast(? as jsonb), ?, ?)
                        returning id""")
                .params(reportId, reportId, name, description, datasetId, json.writeValueAsString(visual),
                        json.writeValueAsString(query), note, userId)
                .query(Long.class).single();
        jdbc.sql("""
                        update bi_report set latest_version_id = ?, name = ?, description = ?, updated_by = ?,
                               updated_at = now()
                        where id = ?""")
                .params(versionId, name, description, userId, reportId).update();
        return versionId;
    }

    public Optional<VersionView> version(long reportId, long versionId) {
        return jdbc.sql("""
                        select v.id, v.version_no, v.name, v.description, v.dataset_id, v.visual::text as visual,
                               v.query::text as query, v.note, u.username as created_by, v.created_at,
                               (r.published_version_id = v.id) as published
                        from bi_report_version v
                        join bi_report r on r.id = v.report_id
                        join app_user u on u.id = v.created_by
                        where v.report_id = ? and v.id = ?""")
                .params(reportId, versionId)
                .query((rs, i) -> new VersionView(rs.getLong("id"), rs.getInt("version_no"), rs.getString("name"),
                        rs.getString("description"), rs.getLong("dataset_id"),
                        json.readValue(rs.getString("visual"), VisualSpec.class),
                        json.readValue(rs.getString("query"), QueryDefinition.class), rs.getString("note"),
                        rs.getString("created_by"), rs.getObject("created_at", OffsetDateTime.class),
                        rs.getBoolean("published")))
                .optional();
    }

    public List<VersionSummary> versions(long reportId) {
        return jdbc.sql("""
                        select v.id, v.version_no, v.name, v.note, u.username as created_by, v.created_at,
                               (r.published_version_id = v.id) as published, (r.latest_version_id = v.id) as latest
                        from bi_report_version v
                        join bi_report r on r.id = v.report_id
                        join app_user u on u.id = v.created_by
                        where v.report_id = ? order by v.version_no desc""")
                .param(reportId)
                .query((rs, i) -> new VersionSummary(rs.getLong("id"), rs.getInt("version_no"), rs.getString("name"),
                        rs.getString("note"), rs.getString("created_by"),
                        rs.getObject("created_at", OffsetDateTime.class), rs.getBoolean("published"),
                        rs.getBoolean("latest")))
                .list();
    }

    public void setPublished(long reportId, Long versionId, long userId) {
        if (versionId == null) {
            jdbc.sql("""
                            update bi_report set published_version_id = null, published_by = null, published_at = null
                            where id = ?""")
                    .param(reportId).update();
        } else {
            jdbc.sql("""
                            update bi_report set published_version_id = ?, published_by = ?, published_at = now()
                            where id = ?""")
                    .params(versionId, userId, reportId).update();
        }
    }

    /**
     * Reports the user can see, each in the version they get: editors the latest, viewers the published one
     * (reports never published are left out for them).
     */
    public List<ReportSummary> list(AppUser user, Long workspaceId, Long datasetId, String query) {
        String like = query == null || query.isBlank() ? null
                : "%" + query.trim().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
        return jdbc.sql("""
                        select r.id, r.key, r.workspace_id, w.name as workspace_name, v.name, v.description,
                               v.dataset_id,
                               v.visual ->> 'type' as visual_type, lv.version_no as latest_no,
                               pv.version_no as published_no,
                               (r.published_version_id is distinct from r.latest_version_id) as unpublished,
                               cu.username as created_by, r.created_at, uu.username as updated_by, r.updated_at,
                               r.published_at
                        from bi_report r
                        join workspace w on w.id = r.workspace_id and w.archived_at is null
                        left join workspace_member me on me.workspace_id = r.workspace_id and me.user_id = :userId
                        join bi_report_version lv on lv.id = r.latest_version_id
                        left join bi_report_version pv on pv.id = r.published_version_id
                        join bi_report_version v on v.id = case when :admin or me.role in ('ADMIN', 'CONTRIBUTOR')
                                                               then r.latest_version_id
                                                               else r.published_version_id end
                        join app_user cu on cu.id = r.created_by
                        join app_user uu on uu.id = r.updated_by
                        where (:admin or me.role is not null)
                          and (cast(:workspaceId as bigint) is null or r.workspace_id = :workspaceId)
                          and (cast(:datasetId as bigint) is null or v.dataset_id = :datasetId)
                          and (cast(:like as text) is null or v.name ilike :like or v.description ilike :like)
                        order by lower(v.name), r.id""")
                .param("userId", user.id()).param("admin", user.hasRole(Role.PLATFORM_ADMIN))
                .param("workspaceId", workspaceId).param("datasetId", datasetId).param("like", like)
                .query((rs, i) -> new ReportSummary(rs.getLong("id"), rs.getLong("workspace_id"),
                        rs.getString("workspace_name"), rs.getString("name"), rs.getString("description"),
                        rs.getLong("dataset_id"), visualType(rs), rs.getInt("latest_no"),
                        rs.getObject("published_no", Integer.class), rs.getBoolean("unpublished"),
                        rs.getString("created_by"), rs.getObject("created_at", OffsetDateTime.class),
                        rs.getString("updated_by"), rs.getObject("updated_at", OffsetDateTime.class),
                        rs.getObject("published_at", OffsetDateTime.class), rs.getString("key")))
                .list();
    }

    public boolean nameTaken(long workspaceId, String name, Long exceptId) {
        return jdbc.sql("""
                        select exists (select 1 from bi_report where workspace_id = ? and lower(name) = lower(?)
                                       and id <> coalesce(?, -1))""")
                .params(workspaceId, name, exceptId).query(Boolean.class).single();
    }

    /** Names of dashboards whose latest or published version shows the report. */
    public List<String> dashboardsUsing(long reportId) {
        return jdbc.sql("""
                        select distinct d.name from bi_dashboard d
                        join bi_dashboard_version v on v.id in (d.latest_version_id, d.published_version_id)
                        where exists (select 1 from bi_layout_tiles(v.layout) t where t @> cast(? as jsonb))
                        order by d.name""")
                .param("{\"reportId\": " + reportId + "}").query(String.class).list();
    }

    /**
     * Reports of the workspace (other than {@code exceptId}) whose latest or published version is marked as a
     * drill-through target ({@code visual.options.drillThrough}); whether the caller may open them is checked later.
     */
    public List<Long> drillThroughCandidates(long workspaceId, long exceptId) {
        return jdbc.sql("""
                        select r.id from bi_report r
                        where r.workspace_id = ? and r.id <> ?
                          and exists (select 1 from bi_report_version v
                                      where v.id in (r.latest_version_id, r.published_version_id)
                                        and v.visual -> 'options' -> 'drillThrough' is not null)
                        order by lower(r.name), r.id""")
                .params(workspaceId, exceptId).query(Long.class).list();
    }

    public void delete(long id) {
        jdbc.sql("update bi_report set latest_version_id = null, published_version_id = null where id = ?")
                .param(id).update();
        jdbc.sql("delete from bi_report where id = ?").param(id).update();
    }

    private static VisualType visualType(ResultSet rs) throws SQLException {
        String type = rs.getString("visual_type");
        try {
            return type == null ? null : VisualType.valueOf(type);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
