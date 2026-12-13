package com.easybi.embed;

import com.easybi.embed.EmbedApi.TokenStatus;
import com.easybi.embed.EmbedApi.TokenView;
import com.easybi.share.ShareApi.ItemType;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Storage of public embed tokens (hashes only). */
@Repository
public class EmbedTokenRepository {

    /** What checking a presented token needs. */
    public record TokenRow(long id, ItemType itemType, long itemId, long createdBy, List<String> allowedOrigins,
                           OffsetDateTime expiresAt, OffsetDateTime revokedAt, long useCount) {
    }

    private static final String VIEW = """
            select t.id, t.item_type, t.item_id, coalesce(d.name, r.name) as item_name, t.label, t.allowed_origins,
                   cu.username as created_by, t.created_at, t.expires_at, t.revoked_at, ru.username as revoked_by,
                   t.use_count, t.last_used_at
            from embed_token t
            left join bi_dashboard d on d.id = t.dashboard_id
            left join bi_report r on r.id = t.report_id
            join app_user cu on cu.id = t.created_by
            left join app_user ru on ru.id = t.revoked_by
            """;

    private final JdbcClient jdbc;

    public EmbedTokenRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public long insert(ItemType type, long itemId, String tokenHash, String label, List<String> origins,
                       OffsetDateTime expiresAt, long createdBy) {
        String column = type == ItemType.DASHBOARD ? "dashboard_id" : "report_id";
        return jdbc.sql("insert into embed_token (" + column + ", token_hash, label, allowed_origins, expires_at, "
                        + "created_by) values (?, ?, ?, ?, ?, ?) returning id")
                .params(itemId, tokenHash, label, String.join(" ", origins), expiresAt, createdBy)
                .query(Long.class).single();
    }

    public Optional<TokenRow> findByHash(String tokenHash) {
        return jdbc.sql("""
                        select id, item_type, item_id, created_by, allowed_origins, expires_at, revoked_at, use_count
                        from embed_token where token_hash = ?""")
                .param(tokenHash)
                .query((rs, i) -> row(rs)).optional();
    }

    public Optional<TokenRow> findById(long id) {
        return jdbc.sql("""
                        select id, item_type, item_id, created_by, allowed_origins, expires_at, revoked_at, use_count
                        from embed_token where id = ?""")
                .param(id)
                .query((rs, i) -> row(rs)).optional();
    }

    public Optional<TokenView> view(long id, Instant now) {
        return jdbc.sql(VIEW + " where t.id = ?").param(id).query((rs, i) -> view(rs, now)).optional();
    }

    public List<TokenView> forItem(ItemType type, long itemId, Instant now) {
        return jdbc.sql(VIEW + " where t.item_type = ? and t.item_id = ? order by t.created_at desc, t.id desc")
                .params(type.name(), itemId).query((rs, i) -> view(rs, now)).list();
    }

    /** Every token, newest first (at most 1,000). */
    public List<TokenView> all(Instant now) {
        return jdbc.sql(VIEW + " order by t.revoked_at is not null, t.created_at desc, t.id desc limit 1000")
                .query((rs, i) -> view(rs, now)).list();
    }

    /** Revokes an active token; false when it was already revoked. */
    public boolean revoke(long id, long revokedBy) {
        return jdbc.sql("update embed_token set revoked_at = now(), revoked_by = ? where id = ? and revoked_at is null")
                .params(revokedBy, id).update() == 1;
    }

    public void countUse(long id) {
        jdbc.sql("update embed_token set use_count = use_count + 1, last_used_at = now() where id = ?")
                .param(id).update();
    }

    private static TokenRow row(ResultSet rs) throws SQLException {
        return new TokenRow(rs.getLong("id"), ItemType.valueOf(rs.getString("item_type")), rs.getLong("item_id"),
                rs.getLong("created_by"), Origins.split(rs.getString("allowed_origins")),
                rs.getObject("expires_at", OffsetDateTime.class), rs.getObject("revoked_at", OffsetDateTime.class),
                rs.getLong("use_count"));
    }

    private static TokenView view(ResultSet rs, Instant now) throws SQLException {
        OffsetDateTime expires = rs.getObject("expires_at", OffsetDateTime.class);
        OffsetDateTime revoked = rs.getObject("revoked_at", OffsetDateTime.class);
        TokenStatus status = revoked != null ? TokenStatus.REVOKED
                : expires.toInstant().isAfter(now) ? TokenStatus.ACTIVE : TokenStatus.EXPIRED;
        return new TokenView(rs.getLong("id"), ItemType.valueOf(rs.getString("item_type")), rs.getLong("item_id"),
                rs.getString("item_name"), rs.getString("label"), Origins.split(rs.getString("allowed_origins")),
                rs.getString("created_by"), rs.getObject("created_at", OffsetDateTime.class), expires, revoked,
                rs.getString("revoked_by"), rs.getLong("use_count"), rs.getObject("last_used_at", OffsetDateTime.class),
                status);
    }
}
