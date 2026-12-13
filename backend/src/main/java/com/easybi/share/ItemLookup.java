package com.easybi.share;

import com.easybi.common.ApiException;
import com.easybi.share.ShareApi.ItemType;
import java.util.Optional;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** The few facts sharing and embedding need about a dashboard or report: its workspace, name and published state. */
@Repository
public class ItemLookup {

    public record ItemRef(ItemType type, long id, long workspaceId, String name, boolean published) {
    }

    private final JdbcClient jdbc;

    public ItemLookup(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<ItemRef> find(ItemType type, long id) {
        String table = type == ItemType.DASHBOARD ? "bi_dashboard" : "bi_report";
        return jdbc.sql("select id, workspace_id, name, published_version_id is not null as published from " + table
                        + " where id = ?")
                .param(id)
                .query((rs, i) -> new ItemRef(type, rs.getLong("id"), rs.getLong("workspace_id"), rs.getString("name"),
                        rs.getBoolean("published")))
                .optional();
    }

    /** The item, or the usual 404. */
    public ItemRef require(ItemType type, long id) {
        return find(type, id).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, type.label() + " not found"));
    }
}
