package com.easybi.workspace;

import com.easybi.common.ApiException;
import com.easybi.identity.AppUser;
import com.easybi.identity.Role;
import com.easybi.workspace.WorkspaceService.MemberRole;
import java.util.Optional;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * The one place that decides what a user may do with content (datasets, reports, dashboards) in a workspace.
 *
 * <p>VIEWER reads published content, CONTRIBUTOR also creates and edits drafts, ADMIN also publishes and deletes.
 * Platform administrators act as ADMIN everywhere. Users outside the workspace get the same 404 as for content
 * that does not exist, so they cannot probe for it; members who lack the role get a 403.
 */
@Service
public class WorkspaceAccess {

    private final JdbcClient jdbc;

    public WorkspaceAccess(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** The user's effective role in an active workspace, or empty when they have none (or it is archived). */
    public Optional<MemberRole> roleIn(AppUser user, long workspaceId) {
        Optional<String> role = jdbc.sql("""
                        select coalesce(m.role, '') from workspace w
                        left join workspace_member m on m.workspace_id = w.id and m.user_id = ?
                        where w.id = ? and w.archived_at is null""")
                .params(user.id(), workspaceId).query(String.class).optional();
        if (role.isEmpty()) {
            return Optional.empty();
        }
        if (user.hasRole(Role.PLATFORM_ADMIN)) {
            return Optional.of(MemberRole.ADMIN);
        }
        return role.get().isEmpty() ? Optional.empty() : Optional.of(MemberRole.valueOf(role.get()));
    }

    /**
     * Requires at least {@code minimum} in the workspace and returns the effective role.
     *
     * @param what the kind of content, for the not-found message ("Dataset", "Report", ...)
     */
    public MemberRole require(AppUser user, long workspaceId, MemberRole minimum, String what) {
        MemberRole role = roleIn(user, workspaceId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, what + " not found"));
        if (!atLeast(role, minimum)) {
            throw new ApiException(HttpStatus.FORBIDDEN, minimum == MemberRole.ADMIN
                    ? "Only workspace administrators can do this"
                    : "Only workspace contributors and administrators can do this");
        }
        return role;
    }

    public static boolean atLeast(MemberRole role, MemberRole minimum) {
        return role != null && rank(role) >= rank(minimum);
    }

    /** Contributors and administrators can see drafts; viewers only published content. */
    public static boolean canEdit(MemberRole role) {
        return atLeast(role, MemberRole.CONTRIBUTOR);
    }

    private static int rank(MemberRole role) {
        return switch (role) {
            case VIEWER -> 0;
            case CONTRIBUTOR -> 1;
            case ADMIN -> 2;
        };
    }
}
