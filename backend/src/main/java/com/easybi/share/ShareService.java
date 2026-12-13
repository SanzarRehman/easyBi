package com.easybi.share;

import com.easybi.audit.AuditService;
import com.easybi.common.ApiException;
import com.easybi.identity.AppUser;
import com.easybi.identity.UserRepository;
import com.easybi.share.ItemLookup.ItemRef;
import com.easybi.share.ShareApi.CreatedLink;
import com.easybi.share.ShareApi.ItemType;
import com.easybi.share.ShareApi.Level;
import com.easybi.share.ShareApi.Redeemed;
import com.easybi.share.ShareApi.SharedItem;
import com.easybi.share.ShareApi.SharesView;
import com.easybi.share.ShareRepository.CreatedRow;
import com.easybi.share.ShareRepository.LinkRow;
import com.easybi.workspace.WorkspaceAccess;
import com.easybi.workspace.WorkspaceService.MemberRole;
import java.util.List;
import java.util.Map;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Sharing one dashboard or report: with people (VIEW or EDIT) and by a revocable organisation link (VIEW for any
 * signed-in user who opens it). Shares are managed by whoever may edit the item (its creator, contributors, EDIT
 * shares) and by workspace administrators; everyone else gets the usual 404 (no access) or 403 (viewers).
 */
@Service
public class ShareService {

    private final ShareRepository shares;
    private final ItemLookup items;
    private final ItemAccess access;
    private final WorkspaceAccess workspaces;
    private final UserRepository users;
    private final AuditService audit;

    public ShareService(ShareRepository shares, ItemLookup items, ItemAccess access, WorkspaceAccess workspaces,
                        UserRepository users, AuditService audit) {
        this.shares = shares;
        this.items = items;
        this.access = access;
        this.workspaces = workspaces;
        this.users = users;
        this.audit = audit;
    }

    public SharesView view(AppUser user, ItemType type, long id) {
        ItemRef item = manageable(user, type, id);
        return new SharesView(type, id, shares.list(type, id, item.workspaceId()),
                shares.activeLink(type, id).orElse(null));
    }

    @Transactional
    public void share(AppUser user, ItemType type, long id, long targetUserId, Level level) {
        ItemRef item = manageable(user, type, id);
        if (level == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Choose VIEW or EDIT");
        }
        if (targetUserId == user.id()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "You cannot share an item with yourself");
        }
        AppUser target = users.findById(targetUserId).map(UserRepository.UserRow::user).filter(AppUser::enabled)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "User not found"));
        if (level == Level.EDIT && workspaces.roleIn(target, item.workspaceId()).isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Only members of the item's workspace can get EDIT; "
                    + "add them to the workspace first, or share with VIEW");
        }
        shares.upsert(type, id, targetUserId, level, user.id());
        audit.record(user.username(), "ITEM_SHARED", type.name(), id, Map.of("user", target.username(),
                "level", level.name()));
    }

    @Transactional
    public void unshare(AppUser user, ItemType type, long id, long targetUserId) {
        manageable(user, type, id);
        if (shares.delete(type, id, targetUserId) == 0) {
            throw new ApiException(HttpStatus.NOT_FOUND, "This item is not shared with that user");
        }
        audit.record(user.username(), "ITEM_UNSHARED", type.name(), id, Map.of("userId", targetUserId));
    }

    /** Creates the item's organisation link; the token is in the answer only. 409 while another link is active. */
    @Transactional
    public CreatedLink createLink(AppUser user, ItemType type, long id) {
        manageable(user, type, id);
        if (shares.activeLink(type, id).isPresent()) {
            throw linkExists();
        }
        String token = SecretTokens.generate(SecretTokens.LINK_PREFIX);
        CreatedRow row;
        try {
            row = shares.insertLink(type, id, SecretTokens.hash(token), user.id());
        } catch (DuplicateKeyException e) {
            throw linkExists();
        }
        audit.record(user.username(), "SHARE_LINK_CREATED", type.name(), id, Map.of("linkId", row.id()));
        return new CreatedLink(row.id(), token, row.createdAt());
    }

    /** Revokes the item's link; everyone who got access by opening it loses that access. */
    @Transactional
    public void revokeLink(AppUser user, ItemType type, long id) {
        manageable(user, type, id);
        long linkId = shares.revokeLink(type, id, user.id())
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "This item has no active link"));
        audit.record(user.username(), "SHARE_LINK_REVOKED", type.name(), id, Map.of("linkId", linkId));
    }

    /** Opens a link: the caller gets VIEW on its item (unless they already have a share of it). */
    @Transactional
    public Redeemed redeem(AppUser user, String token) {
        if (!SecretTokens.wellFormed(token, SecretTokens.LINK_PREFIX)) {
            throw invalidLink();
        }
        LinkRow link = shares.activeLinkByHash(SecretTokens.hash(token)).orElseThrow(ShareService::invalidLink);
        items.find(link.itemType(), link.itemId()).orElseThrow(ShareService::invalidLink);
        if (shares.redeem(link, user.id(), shares.linkCreator(link.id()))) {
            audit.record(user.username(), "SHARE_LINK_OPENED", link.itemType().name(), link.itemId(),
                    Map.of("linkId", link.id()));
        }
        return new Redeemed(link.itemType(), link.itemId());
    }

    public List<SharedItem> sharedWithMe(AppUser user) {
        return shares.sharedWith(user.id());
    }

    /** The item when the caller may manage its shares (they may edit it). */
    private ItemRef manageable(AppUser user, ItemType type, long id) {
        ItemRef item = items.require(type, id);
        access.require(user, type, id, item.workspaceId(), MemberRole.CONTRIBUTOR);
        return item;
    }

    private static ApiException linkExists() {
        return new ApiException(HttpStatus.CONFLICT, "This item already has an active link; revoke it to create a "
                + "new one");
    }

    private static ApiException invalidLink() {
        return new ApiException(HttpStatus.NOT_FOUND, "This share link is not valid (it may have been revoked)");
    }
}
