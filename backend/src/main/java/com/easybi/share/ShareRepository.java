package com.easybi.share;

import com.easybi.share.ShareApi.ItemType;
import com.easybi.share.ShareApi.Level;
import com.easybi.share.ShareApi.LinkInfo;
import com.easybi.share.ShareApi.ShareEntry;
import com.easybi.share.ShareApi.SharedItem;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Storage of item shares and organisation links. Token hashes only; tokens never reach this class. */
@Repository
public class ShareRepository {

    /** A user's share of one item, and whether they are (still) a member of the item's workspace. */
    public record Grant(Level level, boolean workspaceMember) {
    }

    /** An active link found by its token hash. */
    public record LinkRow(long id, ItemType itemType, long itemId) {
    }

    private final JdbcClient jdbc;

    public ShareRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** The user's share of the item, when the item's workspace is active. */
    public Optional<Grant> grant(long userId, ItemType type, long itemId, long workspaceId) {
        return jdbc.sql("""
                        select s.level, m.user_id is not null as member
                        from item_share s
                        join workspace w on w.id = :workspaceId and w.archived_at is null
                        left join workspace_member m on m.workspace_id = w.id and m.user_id = s.user_id
                        where s.item_type = :type and s.item_id = :itemId and s.user_id = :userId""")
                .param("workspaceId", workspaceId).param("type", type.name()).param("itemId", itemId)
                .param("userId", userId)
                .query((rs, i) -> new Grant(Level.valueOf(rs.getString("level")), rs.getBoolean("member")))
                .optional();
    }

    public List<ShareEntry> list(ItemType type, long itemId, long workspaceId) {
        return jdbc.sql("""
                        select s.user_id, u.username, u.display_name, s.level, s.link_id is not null as via_link,
                               m.user_id is not null as member, cu.username as shared_by, s.created_at
                        from item_share s
                        join app_user u on u.id = s.user_id
                        join app_user cu on cu.id = s.created_by
                        left join workspace_member m on m.workspace_id = :workspaceId and m.user_id = s.user_id
                        where s.item_type = :type and s.item_id = :itemId
                        order by lower(coalesce(u.display_name, u.username)), u.id""")
                .param("workspaceId", workspaceId).param("type", type.name()).param("itemId", itemId)
                .query((rs, i) -> new ShareEntry(rs.getLong("user_id"), rs.getString("username"),
                        rs.getString("display_name"), Level.valueOf(rs.getString("level")),
                        rs.getBoolean("via_link"), rs.getBoolean("member"), rs.getString("shared_by"),
                        rs.getObject("created_at", OffsetDateTime.class)))
                .list();
    }

    /** Shares the item with the user at {@code level}; a direct share replaces one that came from a link. */
    public void upsert(ItemType type, long itemId, long userId, Level level, long createdBy) {
        jdbc.sql("insert into item_share (" + type.column() + ", user_id, level, created_by) values (?, ?, ?, ?) "
                        + "on conflict (item_type, item_id, user_id) do update set level = excluded.level, "
                        + "link_id = null, created_by = excluded.created_by, created_at = now()")
                .params(itemId, userId, level.name(), createdBy).update();
    }

    public int delete(ItemType type, long itemId, long userId) {
        return jdbc.sql("delete from item_share where item_type = ? and item_id = ? and user_id = ?")
                .params(type.name(), itemId, userId).update();
    }

    public Optional<LinkInfo> activeLink(ItemType type, long itemId) {
        return jdbc.sql("""
                        select l.id, u.username, l.created_at,
                               (select count(*) from item_share s where s.link_id = l.id) as used_by
                        from item_share_link l
                        join app_user u on u.id = l.created_by
                        where l.item_type = ? and l.item_id = ? and l.revoked_at is null""")
                .params(type.name(), itemId)
                .query((rs, i) -> new LinkInfo(rs.getLong("id"), rs.getString("username"),
                        rs.getObject("created_at", OffsetDateTime.class), rs.getInt("used_by")))
                .optional();
    }

    public CreatedRow insertLink(ItemType type, long itemId, String tokenHash, long createdBy) {
        return jdbc.sql("insert into item_share_link (" + type.column() + ", token_hash, created_by) "
                        + "values (?, ?, ?) returning id, created_at")
                .params(itemId, tokenHash, createdBy)
                .query((rs, i) -> new CreatedRow(rs.getLong("id"), rs.getObject("created_at", OffsetDateTime.class)))
                .single();
    }

    public record CreatedRow(long id, OffsetDateTime createdAt) {
    }

    /** Revokes the item's active link and removes the access it gave. Returns the link id, if there was one. */
    public Optional<Long> revokeLink(ItemType type, long itemId, long revokedBy) {
        Optional<Long> id = jdbc.sql("""
                        update item_share_link set revoked_at = now(), revoked_by = ?
                        where item_type = ? and item_id = ? and revoked_at is null returning id""")
                .params(revokedBy, type.name(), itemId).query(Long.class).optional();
        id.ifPresent(linkId -> jdbc.sql("delete from item_share where link_id = ?").param(linkId).update());
        return id;
    }

    public Optional<LinkRow> activeLinkByHash(String tokenHash) {
        return jdbc.sql("""
                        select id, item_type, item_id from item_share_link
                        where token_hash = ? and revoked_at is null""")
                .param(tokenHash)
                .query((rs, i) -> new LinkRow(rs.getLong("id"), ItemType.valueOf(rs.getString("item_type")),
                        rs.getLong("item_id")))
                .optional();
    }

    /** Gives the user VIEW through the link, unless they already have a share of the item. True when added. */
    public boolean redeem(LinkRow link, long userId, long linkCreator) {
        return jdbc.sql("insert into item_share (" + link.itemType().column() + ", user_id, level, link_id, "
                        + "created_by) values (?, ?, 'VIEW', ?, ?) on conflict (item_type, item_id, user_id) do nothing")
                .params(link.itemId(), userId, link.id(), linkCreator).update() == 1;
    }

    public long linkCreator(long linkId) {
        return jdbc.sql("select created_by from item_share_link where id = ?").param(linkId)
                .query(Long.class).single();
    }

    /** Items shared with the user, in the version they get, newest share first (at most 500). */
    public List<SharedItem> sharedWith(long userId) {
        return jdbc.sql("""
                        select 'DASHBOARD' as item_type, d.id as item_id, v.name, v.description,
                               cast(null as text) as visual_type, s.level, s.link_id is not null as via_link,
                               cu.username as shared_by, s.created_at as shared_at
                        from item_share s
                        join bi_dashboard d on d.id = s.dashboard_id
                        join workspace w on w.id = d.workspace_id and w.archived_at is null
                        left join workspace_member m on m.workspace_id = d.workspace_id and m.user_id = s.user_id
                        join bi_dashboard_version v on v.id = case when s.level = 'EDIT' and m.user_id is not null
                                                                  then d.latest_version_id
                                                                  else d.published_version_id end
                        join app_user cu on cu.id = s.created_by
                        where s.user_id = :userId
                        union all
                        select 'REPORT', r.id, v.name, v.description, v.visual ->> 'type', s.level,
                               s.link_id is not null, cu.username, s.created_at
                        from item_share s
                        join bi_report r on r.id = s.report_id
                        join workspace w on w.id = r.workspace_id and w.archived_at is null
                        left join workspace_member m on m.workspace_id = r.workspace_id and m.user_id = s.user_id
                        join bi_report_version v on v.id = case when s.level = 'EDIT' and m.user_id is not null
                                                               then r.latest_version_id
                                                               else r.published_version_id end
                        join app_user cu on cu.id = s.created_by
                        where s.user_id = :userId
                        order by shared_at desc, item_id desc
                        limit 500""")
                .param("userId", userId)
                .query((rs, i) -> new SharedItem(ItemType.valueOf(rs.getString("item_type")), rs.getLong("item_id"),
                        rs.getString("name"), rs.getString("description"), rs.getString("visual_type"),
                        Level.valueOf(rs.getString("level")), rs.getBoolean("via_link"), rs.getString("shared_by"),
                        rs.getObject("shared_at", OffsetDateTime.class)))
                .list();
    }
}
