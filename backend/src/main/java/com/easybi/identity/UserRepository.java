package com.easybi.identity;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** Data access for platform users and their roles. */
@Repository
public class UserRepository {

    private static final String SELECT = """
            select u.id, u.username, u.display_name, u.password_hash, u.enabled, u.created_at,
                   coalesce(array_agg(r.role) filter (where r.role is not null), '{}') as roles
            from app_user u left join app_user_role r on r.user_id = u.id
            """;

    private final JdbcClient jdbc;

    public UserRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public record UserRow(AppUser user, OffsetDateTime createdAt) {
    }

    public Optional<AppUser> findByUsername(String username) {
        return jdbc.sql(SELECT + " where lower(u.username) = lower(?) group by u.id").param(username)
                .query((rs, i) -> map(rs).user()).optional();
    }

    public Optional<UserRow> findById(long id) {
        return jdbc.sql(SELECT + " where u.id = ? group by u.id").param(id).query((rs, i) -> map(rs)).optional();
    }

    public List<UserRow> findAll() {
        return jdbc.sql(SELECT + " group by u.id order by lower(u.username)").query((rs, i) -> map(rs)).list();
    }

    public record DirectoryEntry(long id, String username, String displayName) {
    }

    /** Enabled users whose username or display name contains {@code query} (case-insensitive), by username. */
    public List<DirectoryEntry> directory(String query, int limit) {
        String like = query == null || query.isBlank() ? null
                : "%" + query.trim().toLowerCase(java.util.Locale.ROOT).replace("\\", "\\\\").replace("%", "\\%")
                        .replace("_", "\\_") + "%";
        return jdbc.sql("""
                        select id, username, display_name from app_user
                        where enabled and (cast(:like as text) is null or lower(username) like :like
                                           or lower(display_name) like :like)
                        order by lower(username) limit :limit""")
                .param("like", like).param("limit", limit)
                .query((rs, i) -> new DirectoryEntry(rs.getLong("id"), rs.getString("username"),
                        rs.getString("display_name")))
                .list();
    }

    /** True when the user administers at least one active workspace. */
    public boolean administersAWorkspace(long userId) {
        return jdbc.sql("""
                        select exists (select 1 from workspace_member m join workspace w on w.id = m.workspace_id
                                       where m.user_id = ? and m.role = 'ADMIN' and w.archived_at is null)""")
                .param(userId).query(Boolean.class).single();
    }

    public long count() {
        return jdbc.sql("select count(*) from app_user").query(Long.class).single();
    }

    public boolean existsByUsername(String username) {
        return jdbc.sql("select exists (select 1 from app_user where lower(username) = lower(?))")
                .param(username).query(Boolean.class).single();
    }

    @Transactional
    public long create(String username, String displayName, String passwordHash, Set<Role> roles) {
        long id = jdbc.sql("""
                        insert into app_user (username, display_name, password_hash) values (?, ?, ?) returning id""")
                .params(username, displayName, passwordHash).query(Long.class).single();
        replaceRoles(id, roles);
        return id;
    }

    @Transactional
    public void replaceRoles(long userId, Set<Role> roles) {
        jdbc.sql("delete from app_user_role where user_id = ?").param(userId).update();
        for (Role role : roles) {
            jdbc.sql("insert into app_user_role (user_id, role) values (?, ?)").params(userId, role.name()).update();
        }
        jdbc.sql("update app_user set updated_at = now() where id = ?").param(userId).update();
    }

    public Optional<AppUser> findByIdpSubject(String subject) {
        return jdbc.sql(SELECT + " where u.idp_subject = ? group by u.id").param(subject)
                .query((rs, i) -> map(rs).user()).optional();
    }

    public Optional<String> idpSubjectOf(long userId) {
        return jdbc.sql("select idp_subject from app_user where id = ?").param(userId)
                .query((rs, i) -> Optional.ofNullable(rs.getString(1))).single();
    }

    /** The identity-provider claims captured at the user's last sign-in, as JSON (null for local users). */
    public Optional<String> idpClaimsJson(long userId) {
        return jdbc.sql("select idp_claims::text from app_user where id = ?").param(userId)
                .query((rs, i) -> Optional.ofNullable(rs.getString(1))).optional().flatMap(o -> o);
    }

    @Transactional
    public long createFromIdentityProvider(String subject, String username, String displayName, String claimsJson,
                                           Set<Role> roles) {
        long id = jdbc.sql("""
                        insert into app_user (username, display_name, idp_subject, idp_claims, last_login_at)
                        values (?, ?, ?, cast(? as jsonb), now()) returning id""")
                .params(username, displayName, subject, claimsJson).query(Long.class).single();
        replaceRoles(id, roles);
        return id;
    }

    public void updateFromIdentityProvider(long userId, String subject, String username, String displayName,
                                           String claimsJson) {
        jdbc.sql("""
                        update app_user set idp_subject = ?, username = ?, display_name = ?,
                               idp_claims = cast(? as jsonb), last_login_at = now(), updated_at = now()
                        where id = ?""")
                .params(subject, username, displayName, claimsJson, userId).update();
    }

    public void setEnabled(long userId, boolean enabled) {
        jdbc.sql("update app_user set enabled = ?, updated_at = now() where id = ?").params(enabled, userId).update();
    }

    public void setPasswordHash(long userId, String passwordHash) {
        jdbc.sql("update app_user set password_hash = ?, updated_at = now() where id = ?")
                .params(passwordHash, userId).update();
    }

    private static UserRow map(ResultSet rs) throws SQLException {
        String[] roleNames = (String[]) rs.getArray("roles").getArray();
        Set<Role> roles = roleNames.length == 0 ? EnumSet.noneOf(Role.class)
                : Arrays.stream(roleNames).map(Role::valueOf).collect(Collectors.toCollection(
                        () -> EnumSet.noneOf(Role.class)));
        AppUser user = new AppUser(rs.getLong("id"), rs.getString("username"), rs.getString("display_name"),
                rs.getString("password_hash"), rs.getBoolean("enabled"), roles);
        return new UserRow(user, rs.getObject("created_at", OffsetDateTime.class));
    }
}
