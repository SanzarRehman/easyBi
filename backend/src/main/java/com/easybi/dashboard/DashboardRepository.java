package com.easybi.dashboard;

import com.easybi.dashboard.DashboardApi.DashboardFilter;
import com.easybi.dashboard.DashboardApi.DashboardSummary;
import com.easybi.dashboard.DashboardApi.Layout;
import com.easybi.dashboard.DashboardApi.VersionSummary;
import com.easybi.dashboard.DashboardApi.VersionView;
import com.easybi.identity.AppUser;
import com.easybi.identity.Role;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** Storage of dashboards and their numbered versions. */
@Repository
public class DashboardRepository {

    public record DashboardRow(long id, long workspaceId, String name, long latestVersionId, Long publishedVersionId,
                               int latestVersionNo, Integer publishedVersionNo, String createdBy,
                               OffsetDateTime createdAt, String updatedBy, OffsetDateTime updatedAt,
                               String publishedBy, OffsetDateTime publishedAt, String key) {
    }

    private static final TypeReference<List<DashboardFilter>> FILTERS = new TypeReference<>() { };

    private final JdbcClient jdbc;
    private final JsonMapper json;

    public DashboardRepository(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    public Optional<DashboardRow> find(long id) {
        return jdbc.sql("""
                        select d.id, d.key, d.workspace_id, d.name, d.latest_version_id, d.published_version_id,
                               lv.version_no as latest_no, pv.version_no as published_no, cu.username as created_by,
                               d.created_at, uu.username as updated_by, d.updated_at, pu.username as published_by,
                               d.published_at
                        from bi_dashboard d
                        join bi_dashboard_version lv on lv.id = d.latest_version_id
                        left join bi_dashboard_version pv on pv.id = d.published_version_id
                        join app_user cu on cu.id = d.created_by
                        join app_user uu on uu.id = d.updated_by
                        left join app_user pu on pu.id = d.published_by
                        where d.id = ?""")
                .param(id)
                .query((rs, i) -> new DashboardRow(rs.getLong("id"), rs.getLong("workspace_id"), rs.getString("name"),
                        rs.getLong("latest_version_id"), rs.getObject("published_version_id", Long.class),
                        rs.getInt("latest_no"), rs.getObject("published_no", Integer.class),
                        rs.getString("created_by"), rs.getObject("created_at", OffsetDateTime.class),
                        rs.getString("updated_by"), rs.getObject("updated_at", OffsetDateTime.class),
                        rs.getString("published_by"), rs.getObject("published_at", OffsetDateTime.class),
                        rs.getString("key")))
                .optional();
    }

    public void lock(long id) {
        jdbc.sql("select id from bi_dashboard where id = ? for update").param(id).query(Long.class).optional();
    }

    public long insertDashboard(long workspaceId, String name, String description, long userId) {
        return jdbc.sql("""
                        insert into bi_dashboard (workspace_id, name, description, created_by, updated_by)
                        values (?, ?, ?, ?, ?) returning id""")
                .params(workspaceId, name, description, userId, userId).query(Long.class).single();
    }

    public long addVersion(long dashboardId, String name, String description, Layout layout,
                           List<DashboardFilter> filters, String note, long userId) {
        long versionId = jdbc.sql("""
                        insert into bi_dashboard_version (dashboard_id, version_no, name, description, layout, filters,
                                                          note, created_by)
                        values (?, (select coalesce(max(version_no), 0) + 1 from bi_dashboard_version
                                    where dashboard_id = ?),
                                ?, ?, cast(? as jsonb), cast(? as jsonb), ?, ?)
                        returning id""")
                .params(dashboardId, dashboardId, name, description, json.writeValueAsString(layout),
                        json.writeValueAsString(filters), note, userId)
                .query(Long.class).single();
        jdbc.sql("""
                        update bi_dashboard set latest_version_id = ?, name = ?, description = ?, updated_by = ?,
                               updated_at = now()
                        where id = ?""")
                .params(versionId, name, description, userId, dashboardId).update();
        return versionId;
    }

    public Optional<VersionView> version(long dashboardId, long versionId) {
        return jdbc.sql("""
                        select v.id, v.version_no, v.name, v.description, v.layout::text as layout,
                               v.filters::text as filters, v.note, u.username as created_by, v.created_at,
                               (d.published_version_id = v.id) as published
                        from bi_dashboard_version v
                        join bi_dashboard d on d.id = v.dashboard_id
                        join app_user u on u.id = v.created_by
                        where v.dashboard_id = ? and v.id = ?""")
                .params(dashboardId, versionId)
                .query((rs, i) -> new VersionView(rs.getLong("id"), rs.getInt("version_no"), rs.getString("name"),
                        rs.getString("description"), json.readValue(rs.getString("layout"), Layout.class),
                        json.readValue(rs.getString("filters"), FILTERS), rs.getString("note"),
                        rs.getString("created_by"), rs.getObject("created_at", OffsetDateTime.class),
                        rs.getBoolean("published")))
                .optional();
    }

    public List<VersionSummary> versions(long dashboardId) {
        return jdbc.sql("""
                        select v.id, v.version_no, v.name, v.note, u.username as created_by, v.created_at,
                               (d.published_version_id = v.id) as published, (d.latest_version_id = v.id) as latest
                        from bi_dashboard_version v
                        join bi_dashboard d on d.id = v.dashboard_id
                        join app_user u on u.id = v.created_by
                        where v.dashboard_id = ? order by v.version_no desc""")
                .param(dashboardId)
                .query((rs, i) -> new VersionSummary(rs.getLong("id"), rs.getInt("version_no"), rs.getString("name"),
                        rs.getString("note"), rs.getString("created_by"),
                        rs.getObject("created_at", OffsetDateTime.class), rs.getBoolean("published"),
                        rs.getBoolean("latest")))
                .list();
    }

    public void setPublished(long dashboardId, Long versionId, long userId) {
        if (versionId == null) {
            jdbc.sql("""
                            update bi_dashboard set published_version_id = null, published_by = null,
                                   published_at = null
                            where id = ?""")
                    .param(dashboardId).update();
        } else {
            jdbc.sql("""
                            update bi_dashboard set published_version_id = ?, published_by = ?, published_at = now()
                            where id = ?""")
                    .params(versionId, userId, dashboardId).update();
        }
    }

    /** Dashboards the user can see, each in the version they get (as for reports). */
    public List<DashboardSummary> list(AppUser user, Long workspaceId, String query) {
        String like = query == null || query.isBlank() ? null
                : "%" + query.trim().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
        return jdbc.sql("""
                        select d.id, d.key, d.workspace_id, w.name as workspace_name, v.name, v.description,
                               jsonb_array_length(coalesce(v.layout -> 'tiles', '[]')) as tile_count,
                               lv.version_no as latest_no, pv.version_no as published_no,
                               (d.published_version_id is distinct from d.latest_version_id) as unpublished,
                               cu.username as created_by, d.created_at, uu.username as updated_by, d.updated_at,
                               d.published_at
                        from bi_dashboard d
                        join workspace w on w.id = d.workspace_id and w.archived_at is null
                        left join workspace_member me on me.workspace_id = d.workspace_id and me.user_id = :userId
                        join bi_dashboard_version lv on lv.id = d.latest_version_id
                        left join bi_dashboard_version pv on pv.id = d.published_version_id
                        join bi_dashboard_version v on v.id = case when :admin or me.role in ('ADMIN', 'CONTRIBUTOR')
                                                                  then d.latest_version_id
                                                                  else d.published_version_id end
                        join app_user cu on cu.id = d.created_by
                        join app_user uu on uu.id = d.updated_by
                        where (:admin or me.role is not null)
                          and (cast(:workspaceId as bigint) is null or d.workspace_id = :workspaceId)
                          and (cast(:like as text) is null or v.name ilike :like or v.description ilike :like)
                        order by lower(v.name), d.id""")
                .param("userId", user.id()).param("admin", user.hasRole(Role.PLATFORM_ADMIN))
                .param("workspaceId", workspaceId).param("like", like)
                .query((rs, i) -> new DashboardSummary(rs.getLong("id"), rs.getLong("workspace_id"),
                        rs.getString("workspace_name"), rs.getString("name"), rs.getString("description"),
                        rs.getInt("tile_count"), rs.getInt("latest_no"), rs.getObject("published_no", Integer.class),
                        rs.getBoolean("unpublished"), rs.getString("created_by"),
                        rs.getObject("created_at", OffsetDateTime.class), rs.getString("updated_by"),
                        rs.getObject("updated_at", OffsetDateTime.class),
                        rs.getObject("published_at", OffsetDateTime.class), rs.getString("key")))
                .list();
    }

    public boolean nameTaken(long workspaceId, String name, Long exceptId) {
        return jdbc.sql("""
                        select exists (select 1 from bi_dashboard where workspace_id = ? and lower(name) = lower(?)
                                       and id <> coalesce(?, -1))""")
                .params(workspaceId, name, exceptId).query(Boolean.class).single();
    }

    /** Ids among {@code reportIds} that are reports of the workspace. */
    public List<Long> reportsInWorkspace(long workspaceId, List<Long> reportIds) {
        if (reportIds.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("select id from bi_report where workspace_id = :workspaceId and id in (:ids)")
                .param("workspaceId", workspaceId).param("ids", reportIds).query(Long.class).list();
    }

    public void delete(long id) {
        jdbc.sql("update bi_dashboard set latest_version_id = null, published_version_id = null where id = ?")
                .param(id).update();
        jdbc.sql("delete from bi_dashboard where id = ?").param(id).update();
    }
}
