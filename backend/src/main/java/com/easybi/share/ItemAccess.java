package com.easybi.share;

import com.easybi.common.ApiException;
import com.easybi.identity.AppUser;
import com.easybi.share.ShareApi.ItemType;
import com.easybi.share.ShareApi.Level;
import com.easybi.workspace.WorkspaceAccess;
import com.easybi.workspace.WorkspaceService.MemberRole;
import java.util.Optional;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * What a user may do with one dashboard or report: their workspace role ({@link WorkspaceAccess}), raised by a
 * share of that item. A VIEW share acts as a workspace viewer for the item only; an EDIT share as a contributor,
 * but only while the user is a member of the item's workspace (otherwise it counts as VIEW, so a share never opens
 * the workspace's datasets to an outsider). Shares never give ADMIN (publish, delete, public embeds) and never
 * work in an archived workspace. No role at all is a 404, as for content that does not exist.
 */
@Service
public class ItemAccess {

    private final WorkspaceAccess workspaces;
    private final ShareRepository shares;

    public ItemAccess(WorkspaceAccess workspaces, ShareRepository shares) {
        this.workspaces = workspaces;
        this.shares = shares;
    }

    /** The user's effective role on the item, or empty when they may not see it at all. */
    public Optional<MemberRole> roleOn(AppUser user, ItemType type, long itemId, long workspaceId) {
        Optional<MemberRole> workspaceRole = workspaces.roleIn(user, workspaceId);
        if (workspaceRole.isPresent() && workspaceRole.get() == MemberRole.ADMIN) {
            return workspaceRole;
        }
        Optional<MemberRole> shareRole = shares.grant(user.id(), type, itemId, workspaceId)
                .map(g -> g.level() == Level.EDIT && g.workspaceMember() ? MemberRole.CONTRIBUTOR : MemberRole.VIEWER);
        if (shareRole.isEmpty()) {
            return workspaceRole;
        }
        if (workspaceRole.isEmpty()) {
            return shareRole;
        }
        return WorkspaceAccess.atLeast(workspaceRole.get(), shareRole.get()) ? workspaceRole : shareRole;
    }

    /**
     * Requires at least {@code minimum} on the item and returns the effective role: 404 without any role, 403 with
     * too little.
     */
    public MemberRole require(AppUser user, ItemType type, long itemId, long workspaceId, MemberRole minimum) {
        MemberRole role = roleOn(user, type, itemId, workspaceId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, type.label() + " not found"));
        if (!WorkspaceAccess.atLeast(role, minimum)) {
            throw new ApiException(HttpStatus.FORBIDDEN, minimum == MemberRole.ADMIN
                    ? "Only workspace administrators can do this"
                    : "Only workspace contributors and administrators can do this");
        }
        return role;
    }
}
