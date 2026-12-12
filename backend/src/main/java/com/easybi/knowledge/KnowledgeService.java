package com.easybi.knowledge;

import com.easybi.ai.describe.DescriptionApi.ColumnReview;
import com.easybi.ai.describe.DescriptionApi.ReviewRequest;
import com.easybi.ai.describe.DescriptionApi.ReviewStatus;
import com.easybi.ai.describe.DescriptionService;
import com.easybi.audit.AuditService;
import com.easybi.common.ApiException;
import com.easybi.graph.GraphScope;
import com.easybi.graph.relationship.RelationshipModel.Relationship;
import com.easybi.graph.relationship.RelationshipService;
import com.easybi.graph.relationship.RelationshipService.CreateRequest;
import com.easybi.identity.AppUser;
import com.easybi.knowledge.JoinText.Parsed;
import com.easybi.knowledge.JoinText.Side;
import com.easybi.knowledge.KnowledgeApi.AiUseRequest;
import com.easybi.knowledge.KnowledgeApi.ApplyName;
import com.easybi.knowledge.KnowledgeApi.ApplyResult;
import com.easybi.knowledge.KnowledgeApi.ColumnName;
import com.easybi.knowledge.KnowledgeApi.ColumnNamePage;
import com.easybi.knowledge.KnowledgeApi.DecideRequest;
import com.easybi.knowledge.KnowledgeApi.DecideResult;
import com.easybi.knowledge.KnowledgeApi.Decision;
import com.easybi.knowledge.KnowledgeApi.Failure;
import com.easybi.knowledge.KnowledgeApi.InboxItem;
import com.easybi.knowledge.KnowledgeApi.InboxPage;
import com.easybi.knowledge.KnowledgeApi.InboxType;
import com.easybi.knowledge.KnowledgeApi.ItemRef;
import com.easybi.knowledge.KnowledgeApi.NameMeaning;
import com.easybi.knowledge.KnowledgeApi.Readiness;
import com.easybi.knowledge.KnowledgeApi.TypedJoin;
import com.easybi.knowledge.KnowledgeModel.AiUse;
import com.easybi.knowledge.KnowledgeModel.ColumnRole;
import com.easybi.knowledge.KnowledgeModel.ValueMeaning;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The review workspace of prepared knowledge: how ready each schema is, one inbox of everything awaiting review
 * (description drafts and join candidates), bulk decisions, one meaning for a column name repeated across tables,
 * what the answering AI may use per schema, and joins typed as text.
 */
@Service
public class KnowledgeService {

    static final int MAX_BULK = 200;
    static final int MAX_DESCRIPTION = 500;
    static final int MEANINGS_PER_NAME = 3;
    /** Queries of the last 90 days that read each table, through the datasets they ran on. */
    private static final String USAGE = """
            select dt.table_id, count(*) as uses from bi_query_history h
            join bi_dataset_table dt on dt.dataset_id = h.dataset_id
            where h.executed_at > now() - interval '90 days' group by dt.table_id""";

    private final JdbcClient jdbc;
    private final GraphScope scope;
    private final DescriptionService descriptions;
    private final RelationshipService relationships;
    private final AuditService audit;
    private final JsonMapper json;

    public KnowledgeService(JdbcClient jdbc, GraphScope scope, DescriptionService descriptions,
                            RelationshipService relationships, AuditService audit, JsonMapper json) {
        this.jdbc = jdbc;
        this.scope = scope;
        this.descriptions = descriptions;
        this.relationships = relationships;
        this.audit = audit;
        this.json = json;
    }

    // ---- readiness ---------------------------------------------------------------------------------------------

    /** Readiness of one schema, or of every active schema in the graph scope that has tables. */
    public List<Readiness> readiness(Long schemaId) {
        List<long[]> schemas = new ArrayList<>();
        Map<Long, String> names = new HashMap<>();
        jdbc.sql("""
                        select s.id, s.name from bi_schema s
                        where s.status = 'ACTIVE' and (cast(:id as bigint) is null or s.id = :id)
                          and exists (select 1 from bi_table t where t.schema_id = s.id and t.status = 'ACTIVE')
                        order by s.name""")
                .param("id", schemaId)
                .query(rs -> {
                    if (schemaId != null || scope.accepts(rs.getString("name"))) {
                        schemas.add(new long[] {rs.getLong("id")});
                        names.put(rs.getLong("id"), rs.getString("name"));
                    }
                });
        if (schemaId != null && schemas.isEmpty()) {
            throw new ApiException(HttpStatus.NOT_FOUND, "Schema not found");
        }
        List<Readiness> result = new ArrayList<>();
        for (long[] s : schemas) {
            result.add(readinessOf(s[0], names.get(s[0])));
        }
        return result;
    }

    private Readiness readinessOf(long schemaId, String name) {
        Map<String, Object> t = jdbc.sql("""
                        select count(*) as tables, count(p.table_id) as profiled,
                               count(*) filter (where p.sample_rows = 0) as empty,
                               count(*) filter (where nullif(btrim(t.db_comment), '') is not null
                                                   or t.ai_status in ('SUGGESTED', 'APPROVED')) as described,
                               count(*) filter (where nullif(btrim(t.db_comment), '') is not null
                                                   or t.ai_status = 'APPROVED') as reviewed,
                               count(*) filter (where coalesce(p.sample_rows, 1) > 0) as with_rows,
                               count(*) filter (where coalesce(p.sample_rows, 1) > 0 and exists (
                                   select 1 from bi_relationship r where r.state = 'VERIFIED'
                                     and (r.source_table_id = t.id or r.target_table_id = t.id))) as linked
                        from bi_table t left join bi_table_profile p on p.table_id = t.id
                        where t.schema_id = ? and t.status = 'ACTIVE'""")
                .param(schemaId).query().singleRow();
        Map<String, Object> c = jdbc.sql("""
                        select count(*) as columns,
                               count(*) filter (where nullif(btrim(c.db_comment), '') is not null
                                                   or c.ai_status in ('SUGGESTED', 'APPROVED')) as described,
                               count(*) filter (where nullif(btrim(c.db_comment), '') is not null
                                                   or c.ai_status = 'APPROVED') as reviewed
                        from bi_column c join bi_table t on t.id = c.table_id
                        where t.schema_id = ? and t.status = 'ACTIVE'""")
                .param(schemaId).query().singleRow();
        Map<String, Object> r = jdbc.sql("""
                        select count(*) filter (where r.state = 'VERIFIED') as verified,
                               count(*) filter (where r.state = 'PENDING_REVIEW') as pending
                        from bi_relationship r
                        where r.source_table_id in (select id from bi_table where schema_id = :s and status = 'ACTIVE')
                           or r.target_table_id in (select id from bi_table where schema_id = :s and status = 'ACTIVE')""")
                .param("s", schemaId).query().singleRow();
        int mappings = jdbc.sql("""
                        select count(*) from glossary_term_mapping m
                        where (m.target_type = 'TABLE' and m.canonical_id in (
                                   select canonical_id from bi_table where schema_id = :s))
                           or (m.target_type = 'COLUMN' and m.canonical_id in (
                                   select c.canonical_id from bi_column c join bi_table t on t.id = c.table_id
                                   where t.schema_id = :s))""")
                .param("s", schemaId).query(Integer.class).single();
        int tables = num(t, "tables");
        int profiled = num(t, "profiled");
        int described = num(t, "described");
        int reviewed = num(t, "reviewed");
        int withRows = num(t, "with_rows");
        int linked = num(t, "linked");
        int columns = num(c, "columns");
        int columnsDescribed = num(c, "described");
        int columnsReviewed = num(c, "reviewed");
        int verified = num(r, "verified");
        int pending = num(r, "pending");
        int score = score(tables, profiled, described, reviewed, columns, columnsDescribed, columnsReviewed,
                withRows, linked, verified, pending);
        return new Readiness(schemaId, name, aiUse(schemaId), tables, profiled, num(t, "empty"), described, reviewed,
                columns, columnsDescribed, columnsReviewed, verified, pending, withRows, linked, mappings, score);
    }

    /**
     * 0 to 100: descriptions of tables (20) and columns (15), reviewed tables (20) and columns (15), profiled
     * tables (10), tables with rows that have a verified join (15), and join candidates decided (5).
     */
    static int score(int tables, int profiled, int described, int reviewed, int columns, int columnsDescribed,
                     int columnsReviewed, int withRows, int linked, int verified, int pending) {
        double s = 20 * share(described, tables) + 15 * share(columnsDescribed, columns) + 20 * share(reviewed, tables)
                + 15 * share(columnsReviewed, columns) + 10 * share(profiled, tables) + 15 * share(linked, withRows)
                + 5 * (verified + pending == 0 ? 1 : share(verified, verified + pending));
        return (int) Math.round(s);
    }

    private static double share(int part, int whole) {
        return whole <= 0 ? 0 : Math.min(1.0, (double) part / whole);
    }

    private static int num(Map<String, Object> row, String key) {
        Object v = row.get(key);
        return v == null ? 0 : ((Number) v).intValue();
    }

    // ---- inbox ---------------------------------------------------------------------------------------------------

    /**
     * Everything awaiting review, most used first. Description drafts of tables with rows come before those of
     * tables that were empty when profiled; join candidates with the highest confidence come first among equals.
     */
    public InboxPage inbox(Long schemaId, InboxType type, int page, int size) {
        int p = Math.max(page, 0);
        int s = Math.clamp(size, 1, 200);
        if (type == InboxType.JOIN) {
            return joins(schemaId, p, s);
        }
        long total = jdbc.sql("""
                        select count(*) from bi_table t
                        where t.status = 'ACTIVE' and (cast(:s as bigint) is null or t.schema_id = :s)
                          and (t.ai_status = 'SUGGESTED' or exists (select 1 from bi_column c
                               where c.table_id = t.id and c.ai_status = 'SUGGESTED'))""")
                .param("s", schemaId).query(Long.class).single();
        List<InboxItem> items = jdbc.sql("""
                        select t.id, s.name as schema_name, t.name, t.ai_description, t.ai_kind,
                               (select count(*) from bi_column c where c.table_id = t.id
                                  and c.ai_status = 'SUGGESTED') as pending_columns,
                               coalesce(u.uses, 0) as uses, p.sample_rows
                        from bi_table t join bi_schema s on s.id = t.schema_id
                        left join (""" + USAGE + """
                        ) u on u.table_id = t.id
                        left join bi_table_profile p on p.table_id = t.id
                        where t.status = 'ACTIVE' and (cast(:s as bigint) is null or t.schema_id = :s)
                          and (t.ai_status = 'SUGGESTED' or exists (select 1 from bi_column c
                               where c.table_id = t.id and c.ai_status = 'SUGGESTED'))
                        order by uses desc, (p.sample_rows = 0) nulls first, s.name, t.name
                        limit :limit offset :offset""")
                .param("s", schemaId).param("limit", s).param("offset", p * s)
                .query((rs, i) -> {
                    long rows = rs.getLong("sample_rows");
                    Boolean empty = rs.wasNull() ? null : rows == 0;
                    String kind = rs.getString("ai_kind");
                    String text = rs.getString("ai_description");
                    return new InboxItem(InboxType.DESCRIPTION, rs.getLong("id"), rs.getString("schema_name"),
                            rs.getString("name"), (kind == null ? "" : kind + " · ")
                                    + (text == null ? "Column drafts only" : DescriptionService.cap(text, 240)),
                            null, rs.getLong("uses"), rs.getInt("pending_columns"), empty);
                })
                .list();
        return new InboxPage(items, p, s, total);
    }

    private InboxPage joins(Long schemaId, int p, int s) {
        String scopeFilter = """
                r.state = 'PENDING_REVIEW' and (cast(:s as bigint) is null
                    or r.source_table_id in (select id from bi_table where schema_id = :s)
                    or r.target_table_id in (select id from bi_table where schema_id = :s))""";
        long total = jdbc.sql("select count(*) from bi_relationship r where " + scopeFilter)
                .param("s", schemaId).query(Long.class).single();
        List<InboxItem> items = jdbc.sql("""
                        select r.id, r.confidence, r.source_columns, r.target_columns, r.discovery_method, r.evidence,
                               ss.name as schema_name, st.name as source_table, tt.name as target_table,
                               coalesce(us.uses, 0) + coalesce(ut.uses, 0) as uses
                        from bi_relationship r
                        join bi_table st on st.id = r.source_table_id join bi_schema ss on ss.id = st.schema_id
                        join bi_table tt on tt.id = r.target_table_id
                        left join (""" + USAGE + """
                        ) us on us.table_id = r.source_table_id
                        left join (""" + USAGE + """
                        ) ut on ut.table_id = r.target_table_id
                        where""" + " " + scopeFilter + """
                        order by uses desc, r.confidence desc, st.name, tt.name
                        limit :limit offset :offset""")
                .param("s", schemaId).param("limit", s).param("offset", p * s)
                .query((rs, i) -> new InboxItem(InboxType.JOIN, rs.getLong("id"), rs.getString("schema_name"),
                        rs.getString("source_table") + "." + columns(rs.getArray("source_columns")) + " = "
                                + rs.getString("target_table") + "." + columns(rs.getArray("target_columns")),
                        joinDetail(rs.getString("discovery_method"), rs.getString("evidence")),
                        rs.getDouble("confidence"), rs.getLong("uses"), 0, null))
                .list();
        return new InboxPage(items, p, s, total);
    }

    /** How a suggested join was found, and what a data check said: "Found by name inference · 98% of 340 values found". */
    String joinDetail(String method, String evidence) {
        String how = "VALUE_PROFILE".equals(method) ? "Found in the data"
                : "Found by " + method.toLowerCase(Locale.ROOT).replace('_', ' ');
        JsonNode overlap = evidence == null ? null : json.readTree(evidence).get("valueOverlap");
        if (overlap == null || !overlap.isObject()) {
            return how;
        }
        int checked = overlap.path("checked").asInt(0);
        long pct = Math.round(overlap.path("ratio").asDouble(0) * 100);
        return how + " · " + pct + "% of " + checked + (checked == 1 ? " value" : " values") + " found on the other side";
    }

    private static String columns(java.sql.Array array) throws java.sql.SQLException {
        String[] names = (String[]) array.getArray();
        return names.length == 1 ? names[0] : "(" + String.join(", ", names) + ")";
    }

    /** Decides each item on its own: a failure (a missing table, a join already decided) does not stop the rest. */
    public DecideResult decide(AppUser user, DecideRequest request) {
        if (request == null || request.decision() == null || request.items() == null || request.items().isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Give the items and whether to approve or reject them");
        }
        if (request.items().size() > MAX_BULK) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "At most " + MAX_BULK + " items at a time");
        }
        int done = 0;
        List<Failure> failed = new ArrayList<>();
        for (ItemRef item : request.items()) {
            if (item == null || item.type() == null) {
                failed.add(new Failure(null, 0, "Every item needs a type and an id"));
                continue;
            }
            try {
                if (item.type() == InboxType.DESCRIPTION) {
                    decideDescription(user, item.id(), request.decision());
                } else if (request.decision() == Decision.APPROVE) {
                    relationships.approve(user, item.id(), new RelationshipService.ReviewRequest(null));
                } else {
                    relationships.reject(user, item.id(), new RelationshipService.ReviewRequest(null));
                }
                done++;
            } catch (ApiException e) {
                failed.add(new Failure(item.type(), item.id(), e.getMessage()));
            }
        }
        audit.record(user.username(), "KNOWLEDGE_BULK_DECIDED", "KNOWLEDGE", null, Map.of(
                "decision", request.decision().name(), "items", request.items().size(), "done", done,
                "failed", failed.size()));
        return new DecideResult(done, failed);
    }

    /** The table's draft (when pending) and every column draft, as they are. */
    private void decideDescription(AppUser user, long tableId, Decision decision) {
        var view = descriptions.view(tableId);
        ReviewStatus status = decision == Decision.APPROVE ? ReviewStatus.APPROVED : ReviewStatus.REJECTED;
        List<ColumnReview> columns = view.columns().stream().filter(c -> "SUGGESTED".equals(c.aiStatus()))
                .map(c -> new ColumnReview(c.name(), status, null)).toList();
        boolean tablePending = "SUGGESTED".equals(view.aiStatus());
        if (!tablePending && columns.isEmpty()) {
            throw new ApiException(HttpStatus.CONFLICT, "Nothing of this table awaits review");
        }
        descriptions.review(user, tableId, new ReviewRequest(tablePending ? status : null, null, columns));
    }

    // ---- column names --------------------------------------------------------------------------------------------

    /** Column names that occur in at least {@code minTables} tables of the schema, most frequent first. */
    public ColumnNamePage columnNames(long schemaId, String q, int minTables, int page, int size) {
        int p = Math.max(page, 0);
        int s = Math.clamp(size, 1, 200);
        String like = q == null || q.isBlank() ? null : "%" + q.trim().toLowerCase().replace("%", "\\%") + "%";
        String filter = """
                from bi_column c join bi_table t on t.id = c.table_id
                where t.schema_id = :schema and t.status = 'ACTIVE'
                  and (cast(:like as text) is null or lower(c.name) like :like)""";
        long total = jdbc.sql("select count(*) from (select c.name " + filter
                        + " group by c.name having count(*) >= :min) x")
                .param("schema", schemaId).param("like", like).param("min", Math.max(minTables, 1))
                .query(Long.class).single();
        List<String> names = new ArrayList<>();
        Map<String, int[]> counts = new LinkedHashMap<>();
        jdbc.sql("""
                        select c.name, count(*) as n,
                               count(*) filter (where nullif(btrim(c.db_comment), '') is not null
                                                   or c.ai_status in ('SUGGESTED', 'APPROVED')) as described,
                               count(*) filter (where nullif(btrim(c.db_comment), '') is not null
                                                   or c.ai_status = 'APPROVED') as reviewed
                        """ + filter + """
                         group by c.name having count(*) >= :min order by n desc, c.name
                        limit :limit offset :offset""")
                .param("schema", schemaId).param("like", like).param("min", Math.max(minTables, 1))
                .param("limit", s).param("offset", p * s)
                .query(rs -> {
                    names.add(rs.getString("name"));
                    counts.put(rs.getString("name"), new int[] {rs.getInt("n"), rs.getInt("described"),
                            rs.getInt("reviewed")});
                });
        Map<String, List<NameMeaning>> meanings = new HashMap<>();
        if (!names.isEmpty()) {
            jdbc.sql("""
                            select c.name, c.ai_description, c.ai_role, count(*) as n
                            from bi_column c join bi_table t on t.id = c.table_id
                            where t.schema_id = :schema and t.status = 'ACTIVE' and c.name in (:names)
                              and c.ai_status in ('SUGGESTED', 'APPROVED') and c.ai_description is not null
                            group by c.name, c.ai_description, c.ai_role order by c.name, n desc""")
                    .param("schema", schemaId).param("names", names)
                    .query(rs -> {
                        List<NameMeaning> list = meanings.computeIfAbsent(rs.getString("name"),
                                k -> new ArrayList<>());
                        if (list.size() < MEANINGS_PER_NAME) {
                            list.add(new NameMeaning(rs.getString("ai_description"),
                                    ColumnRole.parse(rs.getString("ai_role")), rs.getInt("n")));
                        }
                    });
        }
        List<ColumnName> items = names.stream().map(n -> new ColumnName(n, counts.get(n)[0], counts.get(n)[1],
                counts.get(n)[2], meanings.getOrDefault(n, List.of()))).toList();
        return new ColumnNamePage(items, p, s, total);
    }

    /**
     * One reviewed meaning for every column of a name in the schema (or in the given tables). Without a role, each
     * column keeps its role, unit and code meanings; with one, unit and codes are replaced by the request's.
     */
    @Transactional
    public ApplyResult applyName(AppUser user, ApplyName request) {
        if (request == null || request.name() == null || request.name().isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Give the column name");
        }
        String text = request.description() == null ? "" : DescriptionService.cap(
                DescriptionService.clean(request.description()), MAX_DESCRIPTION);
        if (text.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Write the meaning to give these columns");
        }
        List<ValueMeaning> values = request.values() == null ? List.of()
                : DescriptionService.reviewedValues(request.values());
        String unit = request.unit() == null ? null
                : DescriptionService.cap(DescriptionService.clean(request.unit()), 40);
        boolean overwrite = Boolean.TRUE.equals(request.overwriteReviewed());
        List<Long> tables = request.tableIds() == null || request.tableIds().isEmpty() ? null : request.tableIds();
        int count = jdbc.sql("""
                        update bi_column c set ai_description = :text, ai_status = 'APPROVED',
                               ai_role = coalesce(cast(:role as varchar), c.ai_role),
                               ai_unit = case when :keep then c.ai_unit else cast(:unit as varchar) end,
                               ai_values = case when :keep then c.ai_values else cast(:values as jsonb) end,
                               ai_reviewed_by = :user, ai_reviewed_at = now()
                        from bi_table t
                        where t.id = c.table_id and t.schema_id = :schema and t.status = 'ACTIVE'
                          and c.name = :name and (:overwrite or c.ai_status <> 'APPROVED')
                          and (cast(:all as boolean) or c.table_id in (:tables))""")
                .param("text", text).param("role", request.role() == null ? null : request.role().name())
                .param("unit", unit == null || unit.isEmpty() ? null : unit)
                .param("values", values.isEmpty() ? null : json.writeValueAsString(values))
                .param("user", user.username()).param("schema", request.schemaId()).param("name", request.name())
                .param("overwrite", overwrite).param("all", tables == null).param("keep", request.role() == null)
                .param("tables", tables == null ? List.of(-1L) : tables)
                .update();
        audit.record(user.username(), "KNOWLEDGE_COLUMN_NAME_APPLIED", "SCHEMA", request.schemaId(), Map.of(
                "column", request.name(), "columns", count, "overwriteReviewed", overwrite,
                "tables", tables == null ? "ALL" : tables.size()));
        return new ApplyResult(count);
    }

    // ---- AI use --------------------------------------------------------------------------------------------------

    public AiUse aiUse(long schemaId) {
        return jdbc.sql("select ai_use from knowledge_schema_setting where schema_id = ?").param(schemaId)
                .query(String.class).optional().map(AiUse::valueOf).orElse(AiUse.DRAFTS);
    }

    public Readiness setAiUse(AppUser user, long schemaId, AiUseRequest request) {
        if (request == null || request.aiUse() == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "aiUse must be DRAFTS or APPROVED_ONLY");
        }
        readiness(schemaId);
        jdbc.sql("""
                        insert into knowledge_schema_setting (schema_id, ai_use, updated_by) values (?, ?, ?)
                        on conflict (schema_id) do update set ai_use = excluded.ai_use,
                            updated_by = excluded.updated_by, updated_at = now()""")
                .params(schemaId, request.aiUse().name(), user.username()).update();
        audit.record(user.username(), "KNOWLEDGE_AI_USE_CHANGED", "SCHEMA", schemaId,
                Map.of("aiUse", request.aiUse().name()));
        return readiness(schemaId).getFirst();
    }

    // ---- typed joins ---------------------------------------------------------------------------------------------

    /** Creates a verified, hand-made join from text such as {@code orders.customer_id = customer.id}. */
    public Relationship typedJoin(AppUser user, TypedJoin request) {
        if (request == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Type a join as table.column = table.column");
        }
        Parsed parsed = JoinText.parse(request.text());
        long left = table(parsed.left(), request.schemaId());
        long right = table(parsed.right(), request.schemaId());
        String note = request.note() == null || request.note().isBlank() ? "Typed: " + request.text().trim()
                : DescriptionService.cap(DescriptionService.clean(request.note()), 500);
        return relationships.create(user, new CreateRequest(left, parsed.left().columns(), right,
                parsed.right().columns(), null, note));
    }

    private long table(Side side, Long schemaId) {
        if (side.schema() == null && schemaId == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Choose a schema, or write the table as schema.table: '"
                    + side.table() + "'");
        }
        List<Long> ids = jdbc.sql("""
                        select t.id from bi_table t join bi_schema s on s.id = t.schema_id
                        where t.status = 'ACTIVE' and t.name = :table
                          and (case when cast(:schema as text) is null then s.id = :schemaId
                                    else s.name = :schema end)""")
                .param("table", side.table()).param("schema", side.schema()).param("schemaId", schemaId)
                .query(Long.class).list();
        if (ids.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "There is no table '"
                    + (side.schema() == null ? "" : side.schema() + ".") + side.table() + "'");
        }
        if (ids.size() > 1) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Several connections have a table '" + side.schema() + "."
                    + side.table() + "'; choose its schema instead of writing it");
        }
        return ids.getFirst();
    }
}
