package com.easybi.library;

import com.easybi.identity.AppUser;
import com.easybi.identity.Role;
import com.easybi.library.LibraryApi.ItemType;
import com.easybi.library.LibraryApi.LibraryItem;
import com.easybi.library.LibraryApi.Tab;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Everything a user may read, as one list: the single place that decides Library visibility. The rules are those
 * of the content APIs: workspace members (and platform administrators) only, plus dashboards and reports shared
 * with the user (VIEW: published version only), viewers only published dashboards,
 * reports and datasets, archived workspaces never, and conversations only for their owner (administrators
 * included). Favorites and recents are joined onto this list, so an item the user can no longer read disappears
 * from them without anything being deleted.
 */
@Repository
public class LibraryRepository {

    /** Readable items, with the caller's role in the item's workspace ({@code member_role}, null if none). */
    private static final String ITEMS = """
            with items as (
                select 'DASHBOARD' as type, d.id, v.name, v.description, d.workspace_id, w.name as workspace_name,
                       case when d.published_version_id is null then 'DRAFT' else 'PUBLISHED' end as status,
                       d.published_version_id is not null as published, cast(null as text) as visual_type,
                       d.updated_at, uu.username as updated_by, d.created_by, me.role as member_role,
                       sh.level as share_level
                from bi_dashboard d
                join workspace w on w.id = d.workspace_id and w.archived_at is null
                left join workspace_member me on me.workspace_id = d.workspace_id and me.user_id = :userId
                left join item_share sh on sh.item_type = 'DASHBOARD' and sh.item_id = d.id and sh.user_id = :userId
                join bi_dashboard_version v on v.id = case when :admin or me.role in ('ADMIN', 'CONTRIBUTOR')
                                                               or (sh.level = 'EDIT' and me.role is not null)
                                                          then d.latest_version_id else d.published_version_id end
                join app_user uu on uu.id = d.updated_by
                where (:admin or me.role is not null or sh.level is not null)
                union all
                select 'REPORT', r.id, v.name, v.description, r.workspace_id, w.name,
                       case when r.published_version_id is null then 'DRAFT' else 'PUBLISHED' end,
                       r.published_version_id is not null, v.visual ->> 'type',
                       r.updated_at, uu.username, r.created_by, me.role, sh.level
                from bi_report r
                join workspace w on w.id = r.workspace_id and w.archived_at is null
                left join workspace_member me on me.workspace_id = r.workspace_id and me.user_id = :userId
                left join item_share sh on sh.item_type = 'REPORT' and sh.item_id = r.id and sh.user_id = :userId
                join bi_report_version v on v.id = case when :admin or me.role in ('ADMIN', 'CONTRIBUTOR')
                                                            or (sh.level = 'EDIT' and me.role is not null)
                                                       then r.latest_version_id else r.published_version_id end
                join app_user uu on uu.id = r.updated_by
                where (:admin or me.role is not null or sh.level is not null)
                union all
                select 'DATASET', d.id, d.name, d.description, d.workspace_id, w.name, d.status,
                       d.status = 'PUBLISHED', null, d.updated_at, uu.username, d.created_by, me.role, null
                from bi_dataset d
                join workspace w on w.id = d.workspace_id and w.archived_at is null
                left join workspace_member me on me.workspace_id = d.workspace_id and me.user_id = :userId
                join app_user uu on uu.id = d.updated_by
                where (:admin or me.role is not null)
                  and (:admin or me.role in ('ADMIN', 'CONTRIBUTOR') or d.status = 'PUBLISHED')
                union all
                select 'CONVERSATION', c.id, c.title, null, c.workspace_id, w.name, null, null, null,
                       c.updated_at, u.username, c.owner_id, null, null
                from conversation c
                join app_user u on u.id = c.owner_id
                left join workspace w on w.id = c.workspace_id
                where c.owner_id = :userId and c.archived_at is null
                union all
                select 'SPACE', w.id, w.name, w.description, w.id, w.name, null, null, null,
                       coalesce(w.updated_at, w.created_at), u.username, w.created_by, me.role, null
                from workspace w
                join app_user u on u.id = w.created_by
                left join workspace_member me on me.workspace_id = w.id and me.user_id = :userId
                where w.archived_at is null and (:admin or me.role is not null)
            )
            """;

    private static final String FILTERED = ITEMS + """
            select i.*, f.created_at as favorited_at, r.last_viewed_at
            from items i
            left join user_favorite f on f.user_id = :userId and f.item_type = i.type and f.item_id = i.id
            left join user_recent_item r on r.user_id = :userId and r.item_type = i.type and r.item_id = i.id
            where (cast(:type as text) is null or i.type = :type)
              and (cast(:itemId as bigint) is null or i.id = :itemId)
              and (cast(:workspaceId as bigint) is null or i.workspace_id = :workspaceId)
              and (cast(:like as text) is null or i.name ilike :like or i.description ilike :like)
              and (:tab <> 'FAVORITES' or f.user_id is not null)
              and (:tab <> 'RECENT' or r.user_id is not null)
              and (:tab <> 'SHARED' or i.share_level is not null
                   or (i.member_role is not null and i.created_by <> :userId and i.type <> 'CONVERSATION'))
            """;

    private final JdbcClient jdbc;

    public LibraryRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public record Query(Tab tab, ItemType type, String like, Long workspaceId, int page, int size) {
    }

    public List<LibraryItem> list(AppUser user, Query q) {
        return jdbc.sql(FILTERED + """
                        order by case when :tab = 'FAVORITES' then f.created_at
                                      when :tab = 'RECENT' then r.last_viewed_at
                                      else i.updated_at end desc nulls last, i.type, i.id desc
                        limit :size offset :offset""")
                .param("userId", user.id()).param("admin", user.hasRole(Role.PLATFORM_ADMIN))
                .param("type", q.type() == null ? null : q.type().name()).param("itemId", null)
                .param("workspaceId", q.workspaceId()).param("like", q.like()).param("tab", q.tab().name())
                .param("size", q.size()).param("offset", (long) q.page() * q.size())
                .query((rs, i) -> item(rs))
                .list();
    }

    public long count(AppUser user, Query q) {
        return jdbc.sql("select count(*) from (" + FILTERED + ") x")
                .param("userId", user.id()).param("admin", user.hasRole(Role.PLATFORM_ADMIN))
                .param("type", q.type() == null ? null : q.type().name()).param("itemId", null)
                .param("workspaceId", q.workspaceId()).param("like", q.like()).param("tab", q.tab().name())
                .query(Long.class).single();
    }

    /** The item when the user may read it. */
    public Optional<LibraryItem> find(AppUser user, ItemType type, long id) {
        return jdbc.sql(FILTERED)
                .param("userId", user.id()).param("admin", user.hasRole(Role.PLATFORM_ADMIN))
                .param("type", type.name()).param("itemId", id).param("workspaceId", null).param("like", null)
                .param("tab", Tab.ALL.name())
                .query((rs, i) -> item(rs))
                .optional();
    }

    private static LibraryItem item(ResultSet rs) throws SQLException {
        return new LibraryItem(ItemType.valueOf(rs.getString("type")), rs.getLong("id"), rs.getString("name"),
                rs.getString("description"), rs.getObject("workspace_id", Long.class),
                rs.getString("workspace_name"), rs.getString("status"), rs.getObject("published", Boolean.class),
                rs.getString("visual_type"), rs.getObject("updated_at", OffsetDateTime.class),
                rs.getString("updated_by"), rs.getObject("favorited_at", OffsetDateTime.class) != null,
                rs.getObject("last_viewed_at", OffsetDateTime.class));
    }
}
