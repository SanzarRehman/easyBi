package com.easybi.library;

import com.easybi.common.ApiException;
import com.easybi.common.PageResult;
import com.easybi.identity.AppUser;
import com.easybi.library.LibraryApi.ItemType;
import com.easybi.library.LibraryApi.LibraryItem;
import com.easybi.library.LibraryApi.Tab;
import com.easybi.library.LibraryRepository.Query;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * The Library: favorites, recently viewed items, items shared with the caller and everything they may read.
 * Recents are recorded when a user opens a dashboard, report or dataset (the last {@value #MAX_RECENTS} per user).
 */
@Service
public class LibraryService {

    private static final Logger log = LoggerFactory.getLogger(LibraryService.class);
    static final int MAX_RECENTS = 200;

    private final LibraryRepository library;
    private final JdbcClient jdbc;

    public LibraryService(LibraryRepository library, JdbcClient jdbc) {
        this.library = library;
        this.jdbc = jdbc;
    }

    public PageResult<LibraryItem> list(AppUser user, Tab tab, ItemType type, String q, Long workspaceId, int page,
                                        int size) {
        PageResult.check(page, size);
        Query query = new Query(tab, type, PageResult.like(q), workspaceId, page, size);
        List<LibraryItem> items = library.list(user, query);
        long total = items.size() < size && (page == 0 || !items.isEmpty())
                ? (long) page * size + items.size() : library.count(user, query);
        return new PageResult<>(items, page, size, total);
    }

    /** Stars an item the caller may read; 404 for anything else, so nobody can probe for items. */
    public void favorite(AppUser user, ItemType type, long id) {
        library.find(user, type, id)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, type.label() + " not found"));
        jdbc.sql("""
                        insert into user_favorite (user_id, item_type, item_id) values (?, ?, ?)
                        on conflict do nothing""")
                .params(user.id(), type.name(), id).update();
    }

    public void unfavorite(AppUser user, ItemType type, long id) {
        jdbc.sql("delete from user_favorite where user_id = ? and item_type = ? and item_id = ?")
                .params(user.id(), type.name(), id).update();
    }

    /**
     * Records that the user opened an item (called after the item was loaded, so only readable items are recorded).
     * Never fails the request it is part of.
     */
    public void recordView(AppUser user, ItemType type, long id) {
        try {
            boolean inserted = jdbc.sql("""
                            insert into user_recent_item (user_id, item_type, item_id) values (?, ?, ?)
                            on conflict (user_id, item_type, item_id) do update
                                set last_viewed_at = now(), view_count = user_recent_item.view_count + 1
                            returning (xmax = 0) as inserted""")
                    .params(user.id(), type.name(), id).query(Boolean.class).single();
            if (inserted) {
                jdbc.sql("""
                                delete from user_recent_item where user_id = :userId and (item_type, item_id) in (
                                    select item_type, item_id from user_recent_item where user_id = :userId
                                    order by last_viewed_at desc offset :keep)""")
                        .param("userId", user.id()).param("keep", MAX_RECENTS).update();
            }
        } catch (RuntimeException e) {
            log.warn("Could not record a view of {} {} by user {}", type, id, user.id(), e);
        }
    }

    /** Removes favorites and recents whose item no longer exists. */
    public int removeDangling() {
        String gone = """
                (item_type = 'DASHBOARD' and not exists (select 1 from bi_dashboard x where x.id = item_id))
                or (item_type = 'REPORT' and not exists (select 1 from bi_report x where x.id = item_id))
                or (item_type = 'DATASET' and not exists (select 1 from bi_dataset x where x.id = item_id))
                or (item_type = 'CONVERSATION' and not exists (select 1 from conversation x where x.id = item_id))
                or (item_type = 'SPACE' and not exists (select 1 from workspace x where x.id = item_id))""";
        return jdbc.sql("delete from user_favorite where " + gone).update()
                + jdbc.sql("delete from user_recent_item where " + gone).update();
    }
}
