package com.easybi.catalog;

import com.easybi.catalog.CatalogViews.ColumnHit;
import com.easybi.catalog.CatalogViews.ColumnView;
import com.easybi.catalog.CatalogViews.ConstraintView;
import com.easybi.catalog.CatalogViews.IndexView;
import com.easybi.catalog.CatalogViews.Overview;
import com.easybi.catalog.CatalogViews.Page;
import com.easybi.catalog.CatalogViews.RelationshipView;
import com.easybi.catalog.CatalogViews.ScanChangeView;
import com.easybi.catalog.CatalogViews.ScanJobView;
import com.easybi.catalog.CatalogViews.SchemaView;
import com.easybi.catalog.CatalogViews.SearchResult;
import com.easybi.catalog.CatalogViews.TableDetail;
import com.easybi.catalog.CatalogViews.TableHit;
import com.easybi.catalog.CatalogViews.TableSummary;
import com.easybi.catalog.CatalogViews.TermHint;
import com.easybi.glossary.GlossaryLookup;
import com.easybi.glossary.GlossaryLookup.MatchedTerm;
import com.easybi.glossary.GlossaryLookup.Target;
import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/** Read side of the metadata catalog: browse, detail, search and scan history. */
@Service
public class CatalogQueryService {

    static final int MAX_PAGE_SIZE = 500;
    static final int MAX_SEARCH_RESULTS = 100;
    /** Approved glossary terms whose mapped tables and columns a search adds. */
    static final int MAX_SEARCH_TERMS = 5;

    private final JdbcClient jdbc;
    private final GlossaryLookup glossary;

    public CatalogQueryService(JdbcClient jdbc, GlossaryLookup glossary) {
        this.jdbc = jdbc;
        this.glossary = glossary;
    }

    public Overview overview() {
        return overview(null);
    }

    /** Counts over every connection, or over one ({@code connectionId}). */
    public Overview overview(Long connectionId) {
        String key = connectionKey(connectionId);
        String inSource = " and (cast(:key as text) is null or t.schema_id in "
                + "(select id from bi_schema where source_id = cast(:key as text)))";
        return jdbc.sql("""
                select (select count(*) from bi_schema where status = 'ACTIVE'
                            and (cast(:key as text) is null or source_id = cast(:key as text))) as schemas,
                       (select count(*) from bi_table t where status = 'ACTIVE'
                            and object_type in ('TABLE', 'PARTITIONED_TABLE', 'FOREIGN_TABLE') %1$s) as tables,
                       (select count(*) from bi_table t where status = 'ACTIVE'
                            and object_type in ('VIEW', 'MATERIALIZED_VIEW') %1$s) as views,
                       (select count(*) from bi_column c join bi_table t on t.id = c.table_id
                            where t.status = 'ACTIVE' %1$s) as columns,
                       (select count(*) from bi_constraint k join bi_table t on t.id = k.table_id
                            where t.status = 'ACTIVE' and k.constraint_type = 'FOREIGN_KEY' %1$s) as foreign_keys,
                       (select count(*) from bi_table t where status = 'ACTIVE' and ai_description is not null %1$s)
                            as ai_described""".formatted(inSource))
                .param("key", key)
                .query((rs, i) -> new Overview(rs.getLong("schemas"), rs.getLong("tables"), rs.getLong("views"),
                        rs.getLong("columns"), rs.getLong("foreign_keys"), rs.getLong("ai_described"),
                        (key == null ? latestScan() : latestScan(key)).orElse(null)))
                .single();
    }

    public List<SchemaView> schemas() {
        return schemas(null);
    }

    /**
     * Active schemas of every connection, or of one ({@code connectionId}). The custom SQL schema is left out while it
     * holds no custom SQL table.
     */
    public List<SchemaView> schemas(Long connectionId) {
        String key = connectionKey(connectionId);
        return jdbc.sql("""
                select s.id, s.name, s.db_comment, s.status, s.source_id, dc.id as connection_id,
                       dc.name as connection_name,
                       dc.type as connection_type,
                       count(t.id) filter (where t.status = 'ACTIVE'
                           and t.object_type in ('TABLE', 'PARTITIONED_TABLE', 'FOREIGN_TABLE')) as tables,
                       count(t.id) filter (where t.status = 'ACTIVE'
                           and t.object_type in ('VIEW', 'MATERIALIZED_VIEW', 'VIRTUAL')) as views
                from bi_schema s left join bi_table t on t.schema_id = s.id
                left join data_connection dc on dc.key = s.source_id
                where s.status = 'ACTIVE' and (cast(:key as text) is null or s.source_id = cast(:key as text))
                group by s.id, dc.id
                having s.name <> :virtualSchema or count(t.id) filter (where t.status = 'ACTIVE') > 0
                order by dc.name nulls last, s.name""")
                .param("key", key)
                .param("virtualSchema", com.easybi.catalog.scan.SourceSnapshot.VIRTUAL_SCHEMA)
                .query((rs, i) -> new SchemaView(rs.getLong("id"), rs.getString("name"), rs.getString("db_comment"),
                        rs.getLong("tables"), rs.getLong("views"), nullableLong(rs, "connection_id"),
                        rs.getString("connection_name"), rs.getString("connection_type"),
                        rs.getString("source_id")))
                .list();
    }

    /** The key of a connection id (null for null); a key no connection has when the id is unknown. */
    private String connectionKey(Long connectionId) {
        if (connectionId == null) {
            return null;
        }
        return jdbc.sql("select key from data_connection where id = ?").param(connectionId).query(String.class)
                .optional().orElse("~none~");
    }

    public Page<TableSummary> tables(long schemaId, String nameFilter, int page, int size) {
        int pageSize = Math.clamp(size, 1, MAX_PAGE_SIZE);
        int offset = Math.max(page, 0) * pageSize;
        String like = nameFilter == null || nameFilter.isBlank() ? null : "%" + escapeLike(nameFilter.trim()) + "%";
        long total = jdbc.sql("""
                        select count(*) from bi_table
                        where schema_id = :schemaId and status = 'ACTIVE'
                          and (cast(:like as text) is null or name ilike cast(:like as text))""")
                .param("schemaId", schemaId).param("like", like)
                .query(Long.class).single();
        List<TableSummary> items = jdbc.sql(TABLE_SUMMARY_SELECT + """
                        where t.schema_id = :schemaId and t.status = 'ACTIVE'
                          and (cast(:like as text) is null or t.name ilike cast(:like as text))
                        order by t.name
                        limit :limit offset :offset""")
                .param("schemaId", schemaId).param("like", like).param("limit", pageSize).param("offset", offset)
                .query(TABLE_SUMMARY_MAPPER).list();
        return new Page<>(items, Math.max(page, 0), pageSize, total);
    }

    public Optional<TableDetail> table(long tableId) {
        Optional<TableSummary> summary = jdbc.sql(TABLE_SUMMARY_SELECT + " where t.id = ?")
                .param(tableId).query(TABLE_SUMMARY_MAPPER).optional();
        if (summary.isEmpty()) {
            return Optional.empty();
        }
        TableDetailRow row = jdbc.sql("""
                        select t.canonical_id, t.view_definition, t.size_bytes, t.status, t.discovered_at, t.updated_at,
                               t.ai_status, j.finished_at as last_scanned_at
                        from bi_table t left join bi_scan_job j on j.id = t.last_seen_scan
                        where t.id = ?""")
                .param(tableId)
                .query((rs, i) -> new TableDetailRow(rs.getString("canonical_id"), rs.getString("view_definition"),
                        nullableLong(rs, "size_bytes"), rs.getString("status"),
                        rs.getObject("discovered_at", OffsetDateTime.class),
                        rs.getObject("updated_at", OffsetDateTime.class), rs.getString("ai_status"),
                        rs.getObject("last_scanned_at", OffsetDateTime.class)))
                .single();

        List<ColumnView> columns = jdbc.sql("""
                        select c.id, c.name, c.ordinal, c.data_type, c.nullable, c.default_value, c.db_comment,
                               c.ai_description, c.ai_status,
                               exists (select 1 from bi_constraint k where k.table_id = c.table_id
                                       and k.constraint_type = 'PRIMARY_KEY' and c.name = any (k.columns)) as primary_key,
                               exists (select 1 from bi_constraint k where k.table_id = c.table_id
                                       and k.constraint_type = 'FOREIGN_KEY' and c.name = any (k.columns)) as foreign_key
                        from bi_column c where c.table_id = ? order by c.ordinal""")
                .param(tableId)
                .query((rs, i) -> new ColumnView(rs.getLong("id"), rs.getString("name"), rs.getInt("ordinal"),
                        rs.getString("data_type"), rs.getBoolean("nullable"), rs.getString("default_value"),
                        rs.getString("db_comment"), rs.getString("ai_description"), rs.getBoolean("primary_key"),
                        rs.getBoolean("foreign_key"), rs.getString("ai_status")))
                .list();

        List<ConstraintView> constraints = jdbc.sql("""
                        select k.name, k.constraint_type, k.columns, k.ref_columns, k.definition,
                               k.ref_table_canonical_id, rt.id as ref_table_id
                        from bi_constraint k left join bi_table rt on rt.canonical_id = k.ref_table_canonical_id
                        where k.table_id = ? order by k.constraint_type, k.name""")
                .param(tableId)
                .query((rs, i) -> new ConstraintView(rs.getString("name"), rs.getString("constraint_type"),
                        textArray(rs, "columns"), rs.getString("ref_table_canonical_id"),
                        nullableLong(rs, "ref_table_id"), textArray(rs, "ref_columns"), rs.getString("definition")))
                .list();

        List<IndexView> indexes = jdbc.sql("""
                        select name, is_unique, is_primary, columns, definition from bi_index
                        where table_id = ? order by name""")
                .param(tableId)
                .query((rs, i) -> new IndexView(rs.getString("name"), rs.getBoolean("is_unique"),
                        rs.getBoolean("is_primary"), textArray(rs, "columns"), rs.getString("definition")))
                .list();

        // Tables whose foreign keys point at this one.
        List<RelationshipView> referencedBy = jdbc.sql("""
                        select k.name, k.columns, k.ref_columns, src.id as table_id, s.name as schema_name,
                               src.name as table_name
                        from bi_constraint k
                        join bi_table src on src.id = k.table_id and src.status = 'ACTIVE'
                        join bi_schema s on s.id = src.schema_id
                        where k.constraint_type = 'FOREIGN_KEY' and k.ref_table_canonical_id = ?
                        order by s.name, src.name, k.name""")
                .param(row.canonicalId())
                .query((rs, i) -> new RelationshipView(rs.getString("name"), rs.getLong("table_id"),
                        rs.getString("schema_name"), rs.getString("table_name"), textArray(rs, "columns"),
                        textArray(rs, "ref_columns")))
                .list();

        return Optional.of(new TableDetail(summary.get(), row.canonicalId(), row.status(), row.viewDefinition(),
                row.sizeBytes(), row.aiStatus(), row.discoveredAt(), row.updatedAt(), row.lastScannedAt(), columns,
                constraints, indexes, referencedBy));
    }

    private record TableDetailRow(String canonicalId, String viewDefinition, Long sizeBytes, String status,
                                  OffsetDateTime discoveredAt, OffsetDateTime updatedAt, String aiStatus,
                                  OffsetDateTime lastScannedAt) {
    }

    /**
     * Finds tables by words in their names, column names and descriptions, and columns by name. Every query word
     * must match (as a prefix); names also match approximately, word by word, so a typo in one word of a long
     * identifier ("approvl" for act_approval_panel_config) still finds it.
     */
    public SearchResult search(String query, int limit) {
        return search(query, limit, null);
    }

    /** As {@link #search(String, int)}, optionally within one connection. */
    public SearchResult search(String query, int limit, Long connectionId) {
        String key = connectionKey(connectionId);
        int max = Math.clamp(limit, 1, MAX_SEARCH_RESULTS);
        List<String> words = searchWords(query);
        if (words.isEmpty()) {
            return new SearchResult(query, List.of(), List.of(), List.of());
        }
        String tsQuery = words.stream().map(w -> w + ":*").collect(Collectors.joining(" & "));
        String joined = String.join("_", words);

        List<TableHit> tables = jdbc.sql("""
                        select t.id, s.name as schema_name, t.name, t.object_type, t.db_comment, t.ai_description,
                               t.ai_status, t.row_estimate, t.column_count, dc.id as connection_id,
                               dc.name as connection_name, dc.type as connection_type,
                               ts_rank_cd(t.search_vector, q) * 2 + similarity(t.name, :name) * 3
                                   + word_similarity(:name, t.name)
                                   + case when lower(t.name) = :name then 5 else 0 end as score
                        from bi_table t
                        join bi_schema s on s.id = t.schema_id
                        left join data_connection dc on dc.key = s.source_id
                        cross join to_tsquery('simple', :tsq) q
                        where t.status = 'ACTIVE' and (t.search_vector @@ q or t.name % :name or :name <% t.name)
                          and (cast(:key as text) is null or s.source_id = cast(:key as text))
                        order by score desc, length(t.name), s.name
                        limit :limit""")
                .param("tsq", tsQuery).param("name", joined).param("limit", max).param("key", key)
                .query((rs, i) -> new TableHit(rs.getLong("id"), rs.getString("schema_name"), rs.getString("name"),
                        rs.getString("object_type"), description(rs), nullableLong(rs, "row_estimate"),
                        rs.getInt("column_count"), rs.getDouble("score"), rs.getString("db_comment"),
                        rs.getString("ai_description"), rs.getString("ai_status"), nullableLong(rs, "connection_id"),
                        rs.getString("connection_name"), rs.getString("connection_type"), null))
                .list();

        List<ColumnHit> columns = jdbc.sql("""
                        select c.id, c.name, c.data_type, t.id as table_id, t.name as table_name,
                               s.name as schema_name, word_similarity(:name, c.name) as score,
                               dc.id as connection_id, dc.name as connection_name
                        from bi_column c
                        join bi_table t on t.id = c.table_id and t.status = 'ACTIVE'
                        join bi_schema s on s.id = t.schema_id
                        left join data_connection dc on dc.key = s.source_id
                        where (c.name ilike :like or c.name % :name or :name <% c.name)
                          and (cast(:key as text) is null or s.source_id = cast(:key as text))
                        order by score desc, length(c.name), s.name, t.name
                        limit :limit""")
                .param("name", joined).param("like", "%" + escapeLike(joined) + "%").param("limit", max)
                .param("key", key)
                .query((rs, i) -> new ColumnHit(rs.getLong("id"), rs.getString("name"), rs.getString("data_type"),
                        rs.getLong("table_id"), rs.getString("schema_name"), rs.getString("table_name"),
                        nullableLong(rs, "connection_id"), rs.getString("connection_name"), null))
                .list();
        return withGlossaryTerms(new SearchResult(query, tables, columns, List.of()), max, key);
    }

    /**
     * Adds the tables and columns mapped to approved glossary terms whose name or a synonym occurs in the query.
     * They come first, marked with the term; a hit found both ways is listed once, with the term.
     */
    private SearchResult withGlossaryTerms(SearchResult found, int max, String key) {
        List<MatchedTerm> terms = glossary.approvedTermsIn(found.query(), MAX_SEARCH_TERMS);
        if (terms.isEmpty()) {
            return found;
        }
        Map<Long, TermHint> tableTerms = new LinkedHashMap<>();
        Map<Long, TermHint> columnTerms = new LinkedHashMap<>();
        for (MatchedTerm term : terms) {
            TermHint hint = new TermHint(term.id(), term.key(), term.name());
            for (Target target : term.targets()) {
                switch (target.type()) {
                    case TABLE -> tableTerms.putIfAbsent(target.tableId(), hint);
                    case COLUMN -> columnTerms.putIfAbsent(target.columnId(), hint);
                    default -> { }
                }
            }
        }
        List<TableHit> tables = new ArrayList<>();
        Set<Long> tableIds = new HashSet<>();
        if (!tableTerms.isEmpty()) {
            jdbc.sql(TABLE_SUMMARY_SELECT + """
                            where t.id in (:ids) and t.status = 'ACTIVE'
                              and (cast(:key as text) is null or s.source_id = cast(:key as text))""")
                    .param("ids", tableTerms.keySet()).param("key", key)
                    .query(TABLE_SUMMARY_MAPPER).list().stream()
                    .sorted(java.util.Comparator.comparing((TableSummary t) -> t.schema() + "." + t.name()))
                    .forEach(t -> {
                        tables.add(new TableHit(t.id(), t.schema(), t.name(), t.objectType(),
                                t.comment() != null ? t.comment() : t.aiDescription(), t.rowEstimate(),
                                t.columnCount(), 100, t.comment(), t.aiDescription(), t.aiStatus(), t.connectionId(),
                                t.connectionName(), t.connectionType(), tableTerms.get(t.id())));
                        tableIds.add(t.id());
                    });
        }
        found.tables().stream().filter(t -> !tableIds.contains(t.id())).forEach(tables::add);

        List<ColumnHit> columns = new ArrayList<>();
        Set<Long> columnIds = new HashSet<>();
        if (!columnTerms.isEmpty()) {
            jdbc.sql("""
                            select c.id, c.name, c.data_type, t.id as table_id, t.name as table_name,
                                   s.name as schema_name, dc.id as connection_id, dc.name as connection_name
                            from bi_column c
                            join bi_table t on t.id = c.table_id and t.status = 'ACTIVE'
                            join bi_schema s on s.id = t.schema_id
                            left join data_connection dc on dc.key = s.source_id
                            where c.id in (:ids) and (cast(:key as text) is null or s.source_id = cast(:key as text))
                            order by s.name, t.name, c.ordinal""")
                    .param("ids", columnTerms.keySet()).param("key", key)
                    .query((rs, i) -> new ColumnHit(rs.getLong("id"), rs.getString("name"), rs.getString("data_type"),
                            rs.getLong("table_id"), rs.getString("schema_name"), rs.getString("table_name"),
                            nullableLong(rs, "connection_id"), rs.getString("connection_name"),
                            columnTerms.get(rs.getLong("id"))))
                    .list()
                    .forEach(c -> {
                        columns.add(c);
                        columnIds.add(c.id());
                    });
        }
        found.columns().stream().filter(c -> !columnIds.contains(c.id())).forEach(columns::add);
        List<TermHint> hints = terms.stream().map(t -> new TermHint(t.id(), t.key(), t.name())).toList();
        return new SearchResult(found.query(), tables.stream().limit(max).toList(),
                columns.stream().limit(max).toList(), hints);
    }

    /** Lower-case letters/digits only: the words are safe to build a tsquery from, whatever the user typed. */
    static List<String> searchWords(String query) {
        if (query == null) {
            return List.of();
        }
        return Arrays.stream(query.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}]+"))
                .filter(w -> !w.isEmpty())
                .limit(8)
                .toList();
    }

    public List<ScanJobView> scanJobs(int limit) {
        return scanJobs(limit, null);
    }

    public List<ScanJobView> scanJobs(int limit, Long connectionId) {
        String key = connectionKey(connectionId);
        return jdbc.sql(SCAN_JOB_SELECT + " where (cast(:key as text) is null or source_id = cast(:key as text))"
                        + " order by id desc limit :limit")
                .param("key", key).param("limit", Math.clamp(limit, 1, 100)).query(SCAN_JOB_MAPPER).list();
    }

    /** The newest scan of one connection. */
    public Optional<ScanJobView> latestScan(String connectionKey) {
        return jdbc.sql(SCAN_JOB_SELECT + " where source_id = ? order by id desc limit 1").param(connectionKey)
                .query(SCAN_JOB_MAPPER).optional();
    }

    public Optional<ScanJobView> scanJob(long id) {
        return jdbc.sql(SCAN_JOB_SELECT + " where id = ?").param(id).query(SCAN_JOB_MAPPER).optional();
    }

    public Optional<ScanJobView> latestScan() {
        return jdbc.sql(SCAN_JOB_SELECT + " order by id desc limit 1").query(SCAN_JOB_MAPPER).optional();
    }

    public List<ScanChangeView> scanChanges(long scanJobId, int limit) {
        return jdbc.sql("""
                        select c.object_type, c.canonical_id, c.change_type, c.occurred_at, t.id as table_id
                        from bi_schema_change c
                        left join bi_table t on c.object_type = 'TABLE' and t.canonical_id = c.canonical_id
                        where c.scan_job_id = ? order by c.id limit ?""")
                .params(scanJobId, Math.clamp(limit, 1, 5000))
                .query((rs, i) -> new ScanChangeView(rs.getString("object_type"), rs.getString("canonical_id"),
                        rs.getString("change_type"), rs.getObject("occurred_at", OffsetDateTime.class),
                        nullableLong(rs, "table_id")))
                .list();
    }

    private static final String TABLE_SUMMARY_SELECT = """
            select t.id, t.schema_id, s.name as schema_name, t.name, t.object_type, t.db_comment, t.ai_description,
                   t.ai_status, t.row_estimate, t.column_count, dc.id as connection_id, dc.name as connection_name,
                   dc.type as connection_type
            from bi_table t join bi_schema s on s.id = t.schema_id
            left join data_connection dc on dc.key = s.source_id
            """;

    private static final RowMapper<TableSummary> TABLE_SUMMARY_MAPPER = (rs, i) -> new TableSummary(
            rs.getLong("id"), rs.getString("schema_name"), rs.getString("name"), rs.getString("object_type"),
            rs.getString("db_comment"), rs.getString("ai_description"), nullableLong(rs, "row_estimate"),
            rs.getInt("column_count"), rs.getLong("schema_id"), rs.getString("ai_status"),
            nullableLong(rs, "connection_id"), rs.getString("connection_name"), rs.getString("connection_type"));

    private static final String SCAN_JOB_SELECT = """
            select id, scan_type, status, triggered_by, started_at, finished_at, source_version, schemas_found,
                   tables_found, columns_found, added_count, changed_count, removed_count, unchanged_count,
                   error_message, source_id
            from bi_scan_job""";

    private static final RowMapper<ScanJobView> SCAN_JOB_MAPPER = (rs, i) -> new ScanJobView(
            rs.getLong("id"), rs.getString("scan_type"), rs.getString("status"), rs.getString("triggered_by"),
            rs.getObject("started_at", OffsetDateTime.class), rs.getObject("finished_at", OffsetDateTime.class),
            rs.getString("source_version"), nullableInt(rs, "schemas_found"), nullableInt(rs, "tables_found"),
            nullableInt(rs, "columns_found"), nullableInt(rs, "added_count"), nullableInt(rs, "changed_count"),
            nullableInt(rs, "removed_count"), nullableInt(rs, "unchanged_count"), rs.getString("error_message"),
            rs.getString("source_id"));

    private static String description(ResultSet rs) throws SQLException {
        String comment = rs.getString("db_comment");
        return comment != null ? comment : rs.getString("ai_description");
    }

    static String escapeLike(String value) {
        return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    private static List<String> textArray(ResultSet rs, String column) throws SQLException {
        Array array = rs.getArray(column);
        return array == null ? List.of() : Arrays.asList((String[]) array.getArray());
    }

    private static Long nullableLong(ResultSet rs, String column) throws SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : value;
    }

    private static Integer nullableInt(ResultSet rs, String column) throws SQLException {
        int value = rs.getInt(column);
        return rs.wasNull() ? null : value;
    }
}
