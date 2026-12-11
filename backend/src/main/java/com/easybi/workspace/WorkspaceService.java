package com.easybi.workspace;

import com.easybi.audit.AuditService;
import com.easybi.common.ApiException;
import com.easybi.identity.AppUser;
import com.easybi.identity.Role;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Workspaces group reports, dashboards and datasets and decide who can see them (IAM-05, IAM-12).
 * Platform administrators can see and manage every workspace; everyone else only those they belong to.
 */
@Service
public class WorkspaceService {

    public enum MemberRole { ADMIN, CONTRIBUTOR, VIEWER }

    /** The fixed palette a space can be shown in. */
    public enum SpaceColor { SLATE, BLUE, TEAL, GREEN, AMBER, ORANGE, RED, PURPLE }

    /** The fixed set of icons a space can show. */
    public enum SpaceIcon {
        FOLDER, CHART, DASHBOARD, DATABASE, USERS, BRIEFCASE, ROCKET, STAR, GLOBE, SHIELD, CART, FACTORY
    }

    /**
     * A workspace ("space") as the caller sees it. The dataset, report and dashboard counts are of the items the
     * caller may read (viewers: published only). {@code favorite} is the caller's own star.
     */
    public record WorkspaceView(long id, String name, String description, String createdBy, OffsetDateTime createdAt,
                                String myRole, long memberCount, SpaceColor color, SpaceIcon icon, long datasetCount,
                                long reportCount, long dashboardCount, boolean favorite, OffsetDateTime updatedAt,
                                String key) {
    }

    /** Name, description and appearance of a space; null color or icon means none. */
    public record SpaceChange(String name, String description, SpaceColor color, SpaceIcon icon) {
    }

    public record MemberView(long userId, String username, String displayName, MemberRole role,
                             OffsetDateTime addedAt) {
    }

    public record WorkspaceDetail(WorkspaceView workspace, List<MemberView> members) {
    }

    private final JdbcClient jdbc;
    private final AuditService audit;

    public WorkspaceService(JdbcClient jdbc, AuditService audit) {
        this.jdbc = jdbc;
        this.audit = audit;
    }

    public List<WorkspaceView> list(AppUser user) {
        return jdbc.sql(SELECT + """
                        where w.archived_at is null and (:admin or me.role is not null)
                        order by lower(w.name)""")
                .param("userId", user.id()).param("admin", user.hasRole(Role.PLATFORM_ADMIN))
                .query((rs, i) -> view(rs))
                .list();
    }

    public WorkspaceDetail get(AppUser user, long workspaceId) {
        WorkspaceView workspace = find(user, workspaceId)
                .filter(w -> w.myRole() != null || user.hasRole(Role.PLATFORM_ADMIN))
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Workspace not found"));
        List<MemberView> members = jdbc.sql("""
                        select m.user_id, u.username, u.display_name, m.role, m.added_at
                        from workspace_member m join app_user u on u.id = m.user_id
                        where m.workspace_id = ? order by lower(u.username)""")
                .param(workspaceId)
                .query((rs, i) -> new MemberView(rs.getLong("user_id"), rs.getString("username"),
                        rs.getString("display_name"), MemberRole.valueOf(rs.getString("role")),
                        rs.getObject("added_at", OffsetDateTime.class)))
                .list();
        return new WorkspaceDetail(workspace, members);
    }

    @Transactional
    public long create(AppUser user, SpaceChange space) {
        String name = space.name();
        String description = space.description();
        if (!(user.hasRole(Role.PLATFORM_ADMIN) || user.hasRole(Role.BI_DEVELOPER) || user.hasRole(Role.DATA_ADMIN))) {
            throw new ApiException(HttpStatus.FORBIDDEN, "You do not have permission to create workspaces");
        }
        long id;
        try {
            id = jdbc.sql("""
                            insert into workspace (name, description, created_by, color, icon)
                            values (?, ?, ?, ?, ?) returning id""")
                    .params(name.trim(), blankToNull(description), user.id(), nameOf(space.color()),
                            nameOf(space.icon()))
                    .query(Long.class).single();
        } catch (DuplicateKeyException e) {
            throw new ApiException(HttpStatus.CONFLICT, "A workspace with that name already exists");
        }
        jdbc.sql("insert into workspace_member (workspace_id, user_id, role) values (?, ?, 'ADMIN')")
                .params(id, user.id()).update();
        audit.record(user.username(), "WORKSPACE_CREATED", "WORKSPACE", id, Map.of("name", name.trim()));
        return id;
    }

    @Transactional
    public void setMember(AppUser user, long workspaceId, long memberUserId, MemberRole role) {
        requireWorkspaceAdmin(user, workspaceId);
        boolean userExists = jdbc.sql("select exists (select 1 from app_user where id = ? and enabled)")
                .param(memberUserId).query(Boolean.class).single();
        if (!userExists) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "No active user with that id");
        }
        if (role != MemberRole.ADMIN) {
            guardLastAdmin(workspaceId, memberUserId);
        }
        jdbc.sql("""
                        insert into workspace_member (workspace_id, user_id, role) values (?, ?, ?)
                        on conflict (workspace_id, user_id) do update set role = excluded.role""")
                .params(workspaceId, memberUserId, role.name()).update();
        audit.record(user.username(), "WORKSPACE_MEMBER_SET", "WORKSPACE", workspaceId,
                Map.of("userId", memberUserId, "role", role.name()));
    }

    @Transactional
    public void removeMember(AppUser user, long workspaceId, long memberUserId) {
        requireWorkspaceAdmin(user, workspaceId);
        guardLastAdmin(workspaceId, memberUserId);
        int removed = jdbc.sql("delete from workspace_member where workspace_id = ? and user_id = ?")
                .params(workspaceId, memberUserId).update();
        if (removed == 0) {
            throw new ApiException(HttpStatus.NOT_FOUND, "That user is not a member of this workspace");
        }
        audit.record(user.username(), "WORKSPACE_MEMBER_REMOVED", "WORKSPACE", workspaceId,
                Map.of("userId", memberUserId));
    }

    /** Renames a space and sets its description and appearance (workspace administrators). */
    @Transactional
    public void update(AppUser user, long workspaceId, SpaceChange change) {
        requireWorkspaceAdmin(user, workspaceId);
        String name = change.name() == null ? "" : change.name().trim();
        if (name.isEmpty() || name.length() > 120) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "A space needs a name of at most 120 characters");
        }
        if (change.description() != null && change.description().length() > 1000) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "The description is too long (max 1000 characters)");
        }
        try {
            jdbc.sql("""
                            update workspace set name = ?, description = ?, color = ?, icon = ?, updated_at = now()
                            where id = ? and archived_at is null""")
                    .params(name, blankToNull(change.description()), nameOf(change.color()), nameOf(change.icon()),
                            workspaceId)
                    .update();
        } catch (DuplicateKeyException e) {
            throw new ApiException(HttpStatus.CONFLICT, "A workspace with that name already exists");
        }
        Map<String, Object> details = new java.util.HashMap<>();
        details.put("name", name);
        details.put("color", nameOf(change.color()));
        details.put("icon", nameOf(change.icon()));
        audit.record(user.username(), "WORKSPACE_UPDATED", "WORKSPACE", workspaceId, details);
    }

    public void archive(AppUser user, long workspaceId) {
        requireWorkspaceAdmin(user, workspaceId);
        jdbc.sql("update workspace set archived_at = now() where id = ? and archived_at is null")
                .param(workspaceId).update();
        audit.record(user.username(), "WORKSPACE_ARCHIVED", "WORKSPACE", workspaceId, Map.of());
    }

    private void requireWorkspaceAdmin(AppUser user, long workspaceId) {
        WorkspaceView workspace = find(user, workspaceId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Workspace not found"));
        boolean allowed = user.hasRole(Role.PLATFORM_ADMIN) || MemberRole.ADMIN.name().equals(workspace.myRole());
        if (!allowed) {
            audit.record(user.username(), "WORKSPACE_ADMIN_ACTION", "WORKSPACE", workspaceId,
                    AuditService.Outcome.DENIED, Map.of());
            // Members who are not admins learn it exists; outsiders get the same answer as for a missing workspace.
            if (workspace.myRole() == null) {
                throw new ApiException(HttpStatus.NOT_FOUND, "Workspace not found");
            }
            throw new ApiException(HttpStatus.FORBIDDEN, "Only workspace administrators can do this");
        }
    }

    /** A workspace must always keep at least one administrator. */
    private void guardLastAdmin(long workspaceId, long memberUserId) {
        long otherAdmins = jdbc.sql("""
                        select count(*) from workspace_member
                        where workspace_id = ? and role = 'ADMIN' and user_id <> ?""")
                .params(workspaceId, memberUserId).query(Long.class).single();
        boolean isAdmin = jdbc.sql("""
                        select exists (select 1 from workspace_member
                                       where workspace_id = ? and user_id = ? and role = 'ADMIN')""")
                .params(workspaceId, memberUserId).query(Boolean.class).single();
        if (isAdmin && otherAdmins == 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "A workspace needs at least one administrator");
        }
    }

    private Optional<WorkspaceView> find(AppUser user, long workspaceId) {
        return jdbc.sql(SELECT + """
                        where w.id = :workspaceId and w.archived_at is null""")
                .param("userId", user.id()).param("admin", user.hasRole(Role.PLATFORM_ADMIN))
                .param("workspaceId", workspaceId)
                .query((rs, i) -> view(rs))
                .optional();
    }

    private static WorkspaceView view(ResultSet rs) throws SQLException {
        return new WorkspaceView(rs.getLong("id"), rs.getString("name"), rs.getString("description"),
                rs.getString("created_by"), rs.getObject("created_at", OffsetDateTime.class),
                rs.getString("my_role"), rs.getLong("member_count"), enumOrNull(SpaceColor.class, rs.getString("color")),
                enumOrNull(SpaceIcon.class, rs.getString("icon")), rs.getLong("dataset_count"),
                rs.getLong("report_count"), rs.getLong("dashboard_count"), rs.getBoolean("favorite"),
                rs.getObject("updated_at", OffsetDateTime.class), rs.getString("key"));
    }

    /** Counts are of what the caller may read: editors (and platform admins) everything, viewers published items. */
    private static final String SELECT = """
            select w.id, w.key, w.name, w.description, u.username as created_by, w.created_at,
                   me.role as my_role, w.color, w.icon, coalesce(w.updated_at, w.created_at) as updated_at,
                   (select count(*) from workspace_member m where m.workspace_id = w.id) as member_count,
                   (select count(*) from bi_dataset d where d.workspace_id = w.id
                      and (:admin or me.role in ('ADMIN', 'CONTRIBUTOR') or d.status = 'PUBLISHED')) as dataset_count,
                   (select count(*) from bi_report r where r.workspace_id = w.id
                      and (:admin or me.role in ('ADMIN', 'CONTRIBUTOR') or r.published_version_id is not null))
                       as report_count,
                   (select count(*) from bi_dashboard b where b.workspace_id = w.id
                      and (:admin or me.role in ('ADMIN', 'CONTRIBUTOR') or b.published_version_id is not null))
                       as dashboard_count,
                   exists (select 1 from user_favorite f where f.user_id = :userId and f.item_type = 'SPACE'
                           and f.item_id = w.id) as favorite
            from workspace w
            join app_user u on u.id = w.created_by
            left join workspace_member me on me.workspace_id = w.id and me.user_id = :userId
            """;

    private static <E extends Enum<E>> E enumOrNull(Class<E> type, String value) {
        if (value == null) {
            return null;
        }
        try {
            return Enum.valueOf(type, value);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static String nameOf(Enum<?> value) {
        return value == null ? null : value.name();
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
