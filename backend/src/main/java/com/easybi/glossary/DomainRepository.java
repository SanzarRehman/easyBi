package com.easybi.glossary;

import com.easybi.glossary.GlossaryApi.DomainRef;
import com.easybi.glossary.GlossaryApi.DomainView;
import com.easybi.glossary.GlossaryApi.UserRef;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Storage of business domains (SEM-01). */
@Repository
class DomainRepository {

    private static final String SELECT = """
            select d.id, d.key, d.name, d.description, d.owner_id, ou.username as owner_username,
                   ou.display_name as owner_display_name, p.id as parent_id, p.key as parent_key,
                   p.name as parent_name,
                   (select count(*) from glossary_term t where t.domain_id = d.id) as term_count,
                   (select count(*) from glossary_domain c where c.parent_id = d.id) as child_count,
                   cu.username as created_by, d.created_at, uu.username as updated_by, d.updated_at
            from glossary_domain d
            left join app_user ou on ou.id = d.owner_id
            left join glossary_domain p on p.id = d.parent_id
            join app_user cu on cu.id = d.created_by
            join app_user uu on uu.id = d.updated_by
            """;

    private static final RowMapper<DomainView> MAPPER = (rs, i) -> new DomainView(rs.getLong("id"),
            rs.getString("key"), rs.getString("name"), rs.getString("description"), owner(rs),
            rs.getObject("parent_id") == null ? null : new DomainRef(rs.getLong("parent_id"),
                    rs.getString("parent_key"), rs.getString("parent_name")),
            rs.getLong("term_count"), rs.getLong("child_count"), rs.getString("created_by"),
            rs.getObject("created_at", OffsetDateTime.class), rs.getString("updated_by"),
            rs.getObject("updated_at", OffsetDateTime.class));

    private final JdbcClient jdbc;

    DomainRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    List<DomainView> list() {
        return jdbc.sql(SELECT + " order by lower(d.name), d.id").query(MAPPER).list();
    }

    Optional<DomainView> find(long id) {
        return jdbc.sql(SELECT + " where d.id = ?").param(id).query(MAPPER).optional();
    }

    long insert(String key, String name, String description, Long ownerId, Long parentId, long userId) {
        return jdbc.sql("""
                        insert into glossary_domain (key, name, description, owner_id, parent_id, created_by,
                                                     updated_by)
                        values (?, ?, ?, ?, ?, ?, ?) returning id""")
                .params(key, name, description, ownerId, parentId, userId, userId).query(Long.class).single();
    }

    void update(long id, String name, String description, Long ownerId, Long parentId, long userId) {
        jdbc.sql("""
                        update glossary_domain set name = ?, description = ?, owner_id = ?, parent_id = ?,
                               updated_by = ?, updated_at = now()
                        where id = ?""")
                .params(name, description, ownerId, parentId, userId, id).update();
    }

    void delete(long id) {
        jdbc.sql("delete from glossary_domain where id = ?").param(id).update();
    }

    /** Whether {@code candidate} is {@code id} or one of its sub-domains, at any depth (a parent would loop). */
    boolean isSelfOrDescendant(long id, long candidate) {
        return jdbc.sql("""
                        with recursive below(id) as (
                            select ?::bigint
                            union
                            select d.id from glossary_domain d join below b on d.parent_id = b.id)
                        select exists (select 1 from below where id = ?)""")
                .params(id, candidate).query(Boolean.class).single();
    }

    boolean userExists(long id) {
        return jdbc.sql("select exists (select 1 from app_user where id = ?)").param(id).query(Boolean.class)
                .single();
    }

    Optional<UserRef> user(long id) {
        return jdbc.sql("select id, username, display_name from app_user where id = ?").param(id)
                .query((rs, i) -> new UserRef(rs.getLong(1), rs.getString(2), rs.getString(3))).optional();
    }

    static UserRef owner(ResultSet rs) throws SQLException {
        long id = rs.getLong("owner_id");
        return rs.wasNull() ? null
                : new UserRef(id, rs.getString("owner_username"), rs.getString("owner_display_name"));
    }
}
