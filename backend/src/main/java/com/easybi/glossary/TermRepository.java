package com.easybi.glossary;

import com.easybi.glossary.GlossaryApi.DomainRef;
import com.easybi.glossary.GlossaryApi.RevisionStatus;
import com.easybi.glossary.GlossaryApi.SynonymView;
import com.easybi.glossary.GlossaryApi.TermRef;
import com.easybi.glossary.GlossaryApi.TermStatus;
import com.easybi.glossary.GlossaryApi.TermSummary;
import com.easybi.glossary.GlossaryApi.UserRef;
import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Storage of glossary terms and their synonyms. */
@Repository
class TermRepository {

    /** A term as stored, with the names the API shows for its references. */
    record TermRow(long id, String key, String name, String definition, TermStatus status, DomainRef domain,
                   UserRef owner, boolean certified, int version, TermRef replacement, String pendingRevision,
                   RevisionStatus revisionStatus, String revisionBy, Long revisionById, OffsetDateTime revisionAt,
                   String reviewComment, String submittedBy, Long submittedById, OffsetDateTime submittedAt,
                   String createdBy, OffsetDateTime createdAt, String updatedBy, OffsetDateTime updatedAt,
                   String approvedBy, OffsetDateTime approvedAt) {
    }

    /** List filters; null means "any". {@code targetKey} requires a mapping of {@code targetType} to that object. */
    record Filter(TermStatus status, Long domainId, String query, GlossaryApi.TargetType targetType,
                  String targetKey) {
    }

    private static final String DETAIL = """
            select t.id, t.key, t.name, t.definition, t.status, t.certified, t.version, t.pending_revision::text
                       as pending_revision, t.revision_status, t.revision_at, t.review_comment, t.submitted_at,
                   t.created_at, t.updated_at, t.approved_at, t.revision_by, t.submitted_by,
                   d.id as domain_id, d.key as domain_key, d.name as domain_name,
                   t.owner_id, ou.username as owner_username, ou.display_name as owner_display_name,
                   r.id as replacement_id, r.key as replacement_key, r.name as replacement_name,
                   r.status as replacement_status,
                   rv.username as revision_by_name, su.username as submitted_by_name, cu.username as created_by_name,
                   uu.username as updated_by_name, au.username as approved_by_name
            from glossary_term t
            left join glossary_domain d on d.id = t.domain_id
            left join app_user ou on ou.id = t.owner_id
            left join glossary_term r on r.id = t.replacement_id
            left join app_user rv on rv.id = t.revision_by
            left join app_user su on su.id = t.submitted_by
            join app_user cu on cu.id = t.created_by
            join app_user uu on uu.id = t.updated_by
            left join app_user au on au.id = t.approved_by
            """;

    private final JdbcClient jdbc;

    TermRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    Optional<TermRow> find(long id) {
        return jdbc.sql(DETAIL + " where t.id = ?").param(id).query((rs, i) -> row(rs)).optional();
    }

    /** Locks the term row for the rest of the transaction, so concurrent workflow actions run one after another. */
    Optional<TermRow> lock(long id) {
        if (jdbc.sql("select id from glossary_term where id = ? for update").param(id).query(Long.class)
                .optional().isEmpty()) {
            return Optional.empty();
        }
        return find(id);
    }

    boolean keyExists(String key) {
        return jdbc.sql("select exists (select 1 from glossary_term where key = ?)").param(key).query(Boolean.class)
                .single();
    }

    boolean liveNameTaken(String name, long exceptId) {
        return jdbc.sql("""
                        select exists (select 1 from glossary_term
                                       where lower(name) = lower(?) and status <> 'DEPRECATED' and id <> ?)""")
                .params(name, exceptId).query(Boolean.class).single();
    }

    long insert(String key, String name, String definition, Long domainId, Long ownerId, boolean certified,
                long userId) {
        return jdbc.sql("""
                        insert into glossary_term (key, name, definition, domain_id, owner_id, certified, created_by,
                                                   updated_by)
                        values (?, ?, ?, ?, ?, ?, ?, ?) returning id""")
                .params(key, name, definition, domainId, ownerId, certified, userId, userId).query(Long.class)
                .single();
    }

    void updateContent(long id, String name, String definition, Long domainId, Long ownerId, boolean certified) {
        jdbc.sql("""
                        update glossary_term set name = ?, definition = ?, domain_id = ?, owner_id = ?, certified = ?
                        where id = ?""")
                .params(name, definition, domainId, ownerId, certified, id).update();
    }

    void saveRevision(long id, String revisionJson, RevisionStatus status, long userId) {
        jdbc.sql("""
                        update glossary_term set pending_revision = cast(? as jsonb), revision_status = ?,
                               revision_by = ?, revision_at = now()
                        where id = ?""")
                .params(revisionJson, status.name(), userId, id).update();
    }

    void setRevisionStatus(long id, RevisionStatus status) {
        jdbc.sql("update glossary_term set revision_status = ? where id = ?").params(status.name(), id).update();
    }

    void clearRevision(long id) {
        jdbc.sql("""
                        update glossary_term set pending_revision = null, revision_status = null, revision_by = null,
                               revision_at = null
                        where id = ?""")
                .param(id).update();
    }

    void setStatus(long id, TermStatus status) {
        jdbc.sql("update glossary_term set status = ? where id = ?").params(status.name(), id).update();
    }

    void markSubmitted(long id, long userId) {
        jdbc.sql("update glossary_term set submitted_by = ?, submitted_at = now() where id = ?").params(userId, id)
                .update();
    }

    void markApproved(long id, long userId) {
        jdbc.sql("update glossary_term set approved_by = ?, approved_at = now() where id = ?").params(userId, id)
                .update();
    }

    void setReviewComment(long id, String comment) {
        jdbc.sql("update glossary_term set review_comment = ? where id = ?").params(comment, id).update();
    }

    void setReplacement(long id, Long replacementId) {
        jdbc.sql("update glossary_term set replacement_id = ? where id = ?").params(replacementId, id).update();
    }

    /** Marks a new saved state: the next version, by this user, now. Returns the new version number. */
    int nextVersion(long id, long userId) {
        return jdbc.sql("""
                        update glossary_term set version = version + 1, updated_by = ?, updated_at = now()
                        where id = ? returning version""")
                .params(userId, id).query(Integer.class).single();
    }

    void delete(long id) {
        jdbc.sql("delete from glossary_term where id = ?").param(id).update();
    }

    /** Terms that name this one as their replacement. */
    List<TermRef> replacing(long id) {
        return jdbc.sql("select id, key, name, status from glossary_term where replacement_id = ? order by name")
                .param(id)
                .query((rs, i) -> new TermRef(rs.getLong("id"), rs.getString("key"), rs.getString("name"),
                        TermStatus.valueOf(rs.getString("status"))))
                .list();
    }

    // ---- synonyms ---------------------------------------------------------------------------------------------

    List<SynonymView> synonyms(long termId) {
        return jdbc.sql("select id, synonym from glossary_synonym where term_id = ? order by lower(synonym), id")
                .param(termId).query((rs, i) -> new SynonymView(rs.getLong("id"), rs.getString("synonym"))).list();
    }

    long addSynonym(long termId, String synonym, long userId) {
        return jdbc.sql("""
                        insert into glossary_synonym (term_id, synonym, created_by) values (?, ?, ?) returning id""")
                .params(termId, synonym, userId).query(Long.class).single();
    }

    Optional<String> removeSynonym(long termId, long synonymId) {
        return jdbc.sql("delete from glossary_synonym where term_id = ? and id = ? returning synonym")
                .params(termId, synonymId).query(String.class).optional();
    }

    /** Rebuilds the search words of a term from its key, name and synonyms. */
    void refreshSearchText(long id) {
        jdbc.sql("""
                        update glossary_term t set search_text = lower(regexp_replace(
                            t.key || ' ' || t.name || ' ' || coalesce((select string_agg(s.synonym, ' ')
                                from glossary_synonym s where s.term_id = t.id), ''), '[^[:alnum:]]+', ' ', 'g'))
                        where t.id = ?""")
                .param(id).update();
    }

    // ---- lists ------------------------------------------------------------------------------------------------

    private static final String LIST_FROM = """
            from glossary_term t
            left join glossary_domain d on d.id = t.domain_id
            left join app_user ou on ou.id = t.owner_id
            left join glossary_term r on r.id = t.replacement_id
            join app_user uu on uu.id = t.updated_by
            where (cast(:status as text) is null or t.status = cast(:status as text))
              and (cast(:domainId as bigint) is null or t.domain_id in (
                    with recursive below(id) as (
                        select cast(:domainId as bigint)
                        union
                        select c.id from glossary_domain c join below b on c.parent_id = b.id)
                    select id from below))
              and (cast(:tsq as text) is null or t.search_vector @@ to_tsquery('simple', cast(:tsq as text))
                   or t.name % cast(:q as text)
                   or exists (select 1 from glossary_synonym s where s.term_id = t.id
                              and s.synonym % cast(:q as text)))
              and (cast(:targetType as text) is null or exists (
                    select 1 from glossary_term_mapping m where m.term_id = t.id
                      and m.target_type = cast(:targetType as text)
                      and (cast(:targetKey as text) is null or m.target_key = cast(:targetKey as text))))
            """;

    long count(Filter filter) {
        return bind(jdbc.sql("select count(*) " + LIST_FROM), filter).query(Long.class).single();
    }

    List<TermSummary> list(Filter filter, int page, int size) {
        String order = filter.query() == null ? "lower(t.name), t.id"
                : "case when lower(t.name) = lower(cast(:q as text)) then 0 else 1 end, "
                + "case when t.search_vector @@ to_tsquery('simple', cast(:tsq as text)) then 0 else 1 end, "
                + "ts_rank(t.search_vector, to_tsquery('simple', cast(:tsq as text))) * 2 "
                + "+ similarity(t.name, cast(:q as text)) desc, lower(t.name), t.id";
        return bind(jdbc.sql("""
                        select t.id, t.key, t.name, t.definition, t.status, t.certified, t.version,
                               t.pending_revision is not null as has_revision, t.updated_at,
                               d.id as domain_id, d.key as domain_key, d.name as domain_name,
                               t.owner_id, ou.username as owner_username, ou.display_name as owner_display_name,
                               r.id as replacement_id, r.key as replacement_key, r.name as replacement_name,
                               r.status as replacement_status, uu.username as updated_by_name,
                               array(select s.synonym from glossary_synonym s where s.term_id = t.id
                                     order by lower(s.synonym)) as synonyms,
                               (select count(*) from glossary_term_mapping m where m.term_id = t.id) as mapping_count
                        """ + LIST_FROM + " order by " + order + " limit :limit offset :offset"), filter)
                .param("limit", size).param("offset", page * size)
                .query((rs, i) -> {
                    TermStatus status = TermStatus.valueOf(rs.getString("status"));
                    return new TermSummary(rs.getLong("id"), rs.getString("key"), rs.getString("name"),
                            rs.getString("definition"), status, domain(rs), DomainRepository.owner(rs),
                            rs.getBoolean("certified") && status == TermStatus.APPROVED, rs.getInt("version"),
                            textArray(rs, "synonyms"), rs.getLong("mapping_count"), rs.getBoolean("has_revision"),
                            replacement(rs), rs.getString("updated_by_name"),
                            rs.getObject("updated_at", OffsetDateTime.class));
                })
                .list();
    }

    private static JdbcClient.StatementSpec bind(JdbcClient.StatementSpec spec, Filter filter) {
        return spec.param("status", filter.status() == null ? null : filter.status().name())
                .param("domainId", filter.domainId())
                .param("tsq", filter.query() == null ? null : tsQuery(filter.query()))
                .param("q", filter.query())
                .param("targetType", filter.targetType() == null ? null : filter.targetType().name())
                .param("targetKey", filter.targetKey());
    }

    /** Every word of the query as a prefix; letters and digits only, so the tsquery is always valid. */
    static String tsQuery(String query) {
        List<String> words = Arrays.stream(GlossaryText.normalize(query).split(" "))
                .filter(w -> !w.isEmpty()).limit(8).toList();
        if (words.isEmpty()) {
            return null;
        }
        return String.join(" & ", words.stream().map(w -> w + ":*").toList());
    }

    // ---- mapping rows -----------------------------------------------------------------------------------------

    private static TermRow row(ResultSet rs) throws SQLException {
        String revision = rs.getString("revision_status");
        return new TermRow(rs.getLong("id"), rs.getString("key"), rs.getString("name"), rs.getString("definition"),
                TermStatus.valueOf(rs.getString("status")), domain(rs), DomainRepository.owner(rs),
                rs.getBoolean("certified"), rs.getInt("version"), replacement(rs), rs.getString("pending_revision"),
                revision == null ? null : RevisionStatus.valueOf(revision), rs.getString("revision_by_name"),
                nullableLong(rs, "revision_by"), rs.getObject("revision_at", OffsetDateTime.class),
                rs.getString("review_comment"), rs.getString("submitted_by_name"), nullableLong(rs, "submitted_by"),
                rs.getObject("submitted_at", OffsetDateTime.class), rs.getString("created_by_name"),
                rs.getObject("created_at", OffsetDateTime.class), rs.getString("updated_by_name"),
                rs.getObject("updated_at", OffsetDateTime.class), rs.getString("approved_by_name"),
                rs.getObject("approved_at", OffsetDateTime.class));
    }

    private static DomainRef domain(ResultSet rs) throws SQLException {
        Long id = nullableLong(rs, "domain_id");
        return id == null ? null : new DomainRef(id, rs.getString("domain_key"), rs.getString("domain_name"));
    }

    private static TermRef replacement(ResultSet rs) throws SQLException {
        Long id = nullableLong(rs, "replacement_id");
        return id == null ? null : new TermRef(id, rs.getString("replacement_key"), rs.getString("replacement_name"),
                TermStatus.valueOf(rs.getString("replacement_status")));
    }

    static Long nullableLong(ResultSet rs, String column) throws SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : value;
    }

    static List<String> textArray(ResultSet rs, String column) throws SQLException {
        Array array = rs.getArray(column);
        return array == null ? List.of() : Arrays.asList((String[]) array.getArray());
    }
}
