package com.easybi.knowledge.docs;

import com.easybi.audit.AuditService;
import com.easybi.common.ApiException;
import com.easybi.glossary.OntologyService;
import com.easybi.graph.GraphScope;
import com.easybi.graph.query.GraphApi.ImpactResult;
import com.easybi.graph.query.GraphApi.NodeView;
import com.easybi.graph.query.GraphApi.ObjectType;
import com.easybi.graph.query.LineageService;
import com.easybi.identity.AppUser;
import com.easybi.knowledge.KnowledgeProperties;
import com.easybi.knowledge.docs.DocumentApi.Decision;
import com.easybi.knowledge.docs.DocumentApi.DocumentImpact;
import com.easybi.knowledge.docs.DocumentApi.DocumentView;
import com.easybi.knowledge.docs.DocumentApi.Excerpt;
import com.easybi.knowledge.docs.DocumentApi.FactDecision;
import com.easybi.knowledge.docs.DocumentApi.FactKind;
import com.easybi.knowledge.docs.DocumentApi.FactPage;
import com.easybi.knowledge.docs.DocumentApi.FactStatus;
import com.easybi.knowledge.docs.DocumentApi.FactView;
import com.easybi.knowledge.docs.DocumentApi.ImpactTable;
import com.easybi.knowledge.docs.DocumentApi.ImpactTerm;
import com.easybi.knowledge.docs.DocumentApi.Kind;
import com.easybi.knowledge.docs.DocumentText.Chunk;
import com.easybi.knowledge.docs.DocumentText.Extracted;
import com.easybi.knowledge.docs.FactMatcher.Match;
import com.easybi.knowledge.docs.FactModel.Clean;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.databind.json.JsonMapper;

/**
 * Knowledge documents: upload (the text is kept in chunks, the file itself is not), the facts read from them,
 * their review, and what a change request touches. Reading is {@link DocumentReader}.
 */
@Service
public class DocumentService {

    static final int MAX_TITLE = 300;
    static final int MAX_NOTE = 1000;
    static final int MAX_BULK = 200;
    static final int MAX_IMPACT_TABLES = 30;

    public record Failure(long id, String error) {
    }

    public record DecideResult(int done, List<Failure> failed) {
    }

    public record DecideMany(List<Long> ids, Decision decision) {
    }

    private final JdbcClient jdbc;
    private final GraphScope scope;
    private final KnowledgeProperties properties;
    private final OntologyService ontology;
    private final FactApplier applier;
    private final LineageService lineage;
    private final AuditService audit;
    private final TransactionTemplate tx;
    private final JsonMapper json;

    public DocumentService(JdbcClient jdbc, GraphScope scope, KnowledgeProperties properties,
                           OntologyService ontology, FactApplier applier, LineageService lineage,
                           AuditService audit, TransactionTemplate tx, JsonMapper json) {
        this.jdbc = jdbc;
        this.scope = scope;
        this.properties = properties;
        this.ontology = ontology;
        this.applier = applier;
        this.lineage = lineage;
        this.audit = audit;
        this.tx = tx;
        this.json = json;
    }

    // ---- documents -----------------------------------------------------------------------------------------------

    public DocumentView upload(AppUser user, Long schemaId, String title, Kind kind, MultipartFile file) {
        if (schemaId == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Choose the schema the document is about");
        }
        String schema = jdbc.sql("select name from bi_schema where id = ? and status = 'ACTIVE'").param(schemaId)
                .query(String.class).optional()
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Schema not found"));
        if (!scope.accepts(schema)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Schema " + schema
                    + " is outside the graph scope (easybi.graph.scope.schemas)");
        }
        if (file == null || file.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Choose a file");
        }
        long max = properties.documentMaxMb() * 1024L * 1024L;
        if (file.getSize() > max) {
            throw new ApiException(HttpStatus.CONTENT_TOO_LARGE, "The document is larger than "
                    + properties.documentMaxMb() + " MB");
        }
        String fileName = FactModel.cap(baseName(file.getOriginalFilename()), MAX_TITLE);
        DocumentText.Type type = DocumentText.type(fileName);
        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "The file could not be read");
        }
        Extracted text = DocumentText.extract(type, bytes, properties.documentChunkChars());
        String name = title == null || title.isBlank() ? fileName.replaceFirst("\\.[A-Za-z]+$", "")
                : FactModel.cap(title.strip(), MAX_TITLE);
        Kind docKind = kind == null ? Kind.OTHER : kind;
        String sha = sha256(bytes);
        jdbc.sql("select title from knowledge_document where schema_id = ? and sha256 = ?").params(schemaId, sha)
                .query(String.class).optional().ifPresent(other -> {
                    throw new ApiException(HttpStatus.CONFLICT, "This file was uploaded already, as “" + other + "”");
                });
        long id = tx.execute(status -> {
            long docId;
            try {
                docId = jdbc.sql("""
                                insert into knowledge_document (schema_id, title, kind, file_name, content_type,
                                    size_bytes, sha256, pages, chars, chunks, uploaded_by)
                                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) returning id""")
                        .params(schemaId, name, docKind.name(), fileName, type.name(), (long) bytes.length, sha,
                                text.pages(), text.chars(), text.chunks().size(), user.username())
                        .query(Long.class).single();
            } catch (DuplicateKeyException e) {
                throw new ApiException(HttpStatus.CONFLICT, "This file was uploaded already");
            }
            for (Chunk c : text.chunks()) {
                jdbc.sql("insert into knowledge_document_chunk (document_id, idx, page, text) values (?, ?, ?, ?)")
                        .params(docId, c.idx(), c.page(), c.text()).update();
            }
            return docId;
        });
        audit.record(user.username(), "KNOWLEDGE_DOCUMENT_UPLOADED", "KNOWLEDGE_DOCUMENT", id, Map.of(
                "schemaId", schemaId, "kind", docKind.name(), "type", type.name(), "bytes", bytes.length,
                "chunks", text.chunks().size()));
        return document(id);
    }

    public List<DocumentView> documents(Long schemaId) {
        return jdbc.sql(VIEW + " where (cast(:s as bigint) is null or d.schema_id = :s) order by d.id desc limit 200")
                .param("s", schemaId).query(this::view).list();
    }

    public DocumentView document(long id) {
        return jdbc.sql(VIEW + " where d.id = :id").param("id", id).query(this::view).optional()
                .orElseThrow(DocumentService::notFound);
    }

    public void delete(AppUser user, long id) {
        DocumentView doc = document(id);
        if ("RUNNING".equals(doc.readStatus())) {
            throw new ApiException(HttpStatus.CONFLICT, "The document is being read; wait until it finishes");
        }
        jdbc.sql("delete from knowledge_document where id = ?").param(id).update();
        audit.record(user.username(), "KNOWLEDGE_DOCUMENT_DELETED", "KNOWLEDGE_DOCUMENT", id, Map.of(
                "title", doc.title(), "approvedFacts", doc.approved()));
    }

    public Excerpt excerpt(long id, int chunk) {
        return jdbc.sql("select idx, page, text from knowledge_document_chunk where document_id = ? and idx = ?")
                .params(id, chunk)
                .query((rs, i) -> new Excerpt(rs.getInt("idx"), (Integer) rs.getObject("page"), rs.getString("text")))
                .optional().orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "No such part of the document"));
    }

    // ---- facts ---------------------------------------------------------------------------------------------------

    public FactPage facts(long documentId, FactStatus status, FactKind kind, int page, int size) {
        document(documentId);
        int limit = Math.max(1, Math.min(size, 200));
        int offset = Math.max(0, page) * limit;
        String where = " " + """
                where f.document_id = :d and (cast(:status as varchar) is null or f.status = :status)
                   and (cast(:kind as varchar) is null or f.kind = :kind)""";
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("d", documentId);
        params.put("status", status == null ? null : status.name());
        params.put("kind", kind == null ? null : kind.name());
        long total = jdbc.sql("select count(*) from knowledge_document_fact f" + where).params(params)
                .query(Long.class).single();
        List<FactView> items = jdbc.sql(FACT + where + " " + """
                order by case f.status when 'PENDING' then 0 else 1 end, f.chunk_idx, f.id
                limit :limit offset :offset""")
                .params(params).param("limit", limit).param("offset", offset).query(this::factRow).list();
        return new FactPage(items, Math.max(0, page), limit, total);
    }

    public FactView fact(long id) {
        return jdbc.sql(FACT + " where f.id = :id").param("id", id).query(this::factRow).optional()
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Fact not found"));
    }

    /** Approves (applying the fact, with the reviewer's edits) or rejects one pending fact. */
    public FactView decide(AppUser user, long factId, FactDecision request) {
        if (request == null || request.decision() == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Say whether to approve or reject the fact");
        }
        FactView fact = fact(factId);
        if (fact.status() != FactStatus.PENDING) {
            throw new ApiException(HttpStatus.CONFLICT, "The fact was " + fact.status().name().toLowerCase(Locale.ROOT)
                    + " already");
        }
        String note = request.note() == null || request.note().isBlank() ? null
                : FactModel.cap(request.note().strip(), MAX_NOTE);
        if (request.decision() == Decision.REJECT) {
            jdbc.sql("""
                            update knowledge_document_fact set status = 'REJECTED', decided_by = ?, decided_at = now(),
                                   note = ? where id = ? and status = 'PENDING'""")
                    .params(user.username(), note, factId).update();
            audit.record(user.username(), "KNOWLEDGE_FACT_REJECTED", "KNOWLEDGE_DOCUMENT", fact.documentId(),
                    Map.of("fact", factId, "kind", fact.kind().name()));
            return fact(factId);
        }
        DocumentView doc = document(fact.documentId());
        Clean clean = FactModel.clean(fact.kind(), request.payload() != null ? request.payload() : fact.payload());
        FactMatcher matcher = new FactMatcher(jdbc, new SchemaNames(jdbc, doc.schemaId()), ontology);
        matcher.canonical(fact.kind(), clean.payload());
        Match match = matcher.match(fact.kind(), clean);
        String source = "From the document “" + doc.title() + "”"
                + (fact.page() == null ? "" : ", page " + fact.page());
        try {
            tx.executeWithoutResult(status -> {
                String applied = applier.apply(user, fact.kind(), clean.payload(), match, source);
                store(factId, clean, match, "APPROVED", applied, user.username(), note);
            });
        } catch (ApiException e) {
            if (request.payload() != null) {
                // Keep the reviewer's edits and the reason, so they can fix the rest.
                store(factId, clean, new Match(match.tableId(), match.table(), match.columnId(), match.current(),
                        FactModel.cap(e.getMessage(), MAX_NOTE)), "PENDING", null, null, null);
            }
            throw e;
        }
        audit.record(user.username(), "KNOWLEDGE_FACT_APPROVED", "KNOWLEDGE_DOCUMENT", fact.documentId(),
                Map.of("fact", factId, "kind", fact.kind().name(), "edited", request.payload() != null));
        return fact(factId);
    }

    public DecideResult decideMany(AppUser user, long documentId, DecideMany request) {
        if (request == null || request.decision() == null || request.ids() == null || request.ids().isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Give the facts and whether to approve or reject them");
        }
        if (request.ids().size() > MAX_BULK) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "At most " + MAX_BULK + " facts at a time");
        }
        int done = 0;
        List<Failure> failed = new ArrayList<>();
        for (Long id : request.ids()) {
            try {
                if (id == null || fact(id).documentId() != documentId) {
                    throw new ApiException(HttpStatus.NOT_FOUND, "Fact not found");
                }
                decide(user, id, new FactDecision(request.decision(), null, null));
                done++;
            } catch (ApiException e) {
                failed.add(new Failure(id == null ? 0 : id, e.getMessage()));
            }
        }
        return new DecideResult(done, failed);
    }

    private void store(long id, Clean clean, Match match, String status, String applied, String by, String note) {
        try {
            jdbc.sql("""
                            update knowledge_document_fact set payload = cast(:payload as jsonb), fact_key = :key,
                                   table_id = :table, column_id = :column, problem = :problem, status = :status,
                                   applied_ref = :applied, decided_by = :by,
                                   decided_at = case when :by is null then null else now() end, note = :note
                            where id = :id""")
                    .param("payload", json.writeValueAsString(clean.payload())).param("key", clean.key())
                    .param("table", match.tableId()).param("column", match.columnId())
                    .param("problem", match.problem()).param("status", status).param("applied", applied)
                    .param("by", by).param("note", note).param("id", id).update();
        } catch (DuplicateKeyException e) {
            throw new ApiException(HttpStatus.CONFLICT, "Another fact of this document says the same");
        }
    }

    // ---- impact --------------------------------------------------------------------------------------------------

    /** The tables the document's facts name (rejected ones aside) and what depends on them. */
    public DocumentImpact impact(AppUser user, long documentId) {
        DocumentView doc = document(documentId);
        SchemaNames names = new SchemaNames(jdbc, doc.schemaId());
        Map<String, ImpactTable> tables = new LinkedHashMap<>();
        jdbc.sql("""
                        select kind, payload::text as payload from knowledge_document_fact
                        where document_id = ? and status <> 'REJECTED' order by chunk_idx, id""")
                .param(documentId)
                .query((rs, i) -> Map.entry(FactKind.valueOf(rs.getString("kind")),
                        json.readTree(rs.getString("payload"))))
                .list().forEach(e -> FactModel.tables(e.getKey(), e.getValue()).forEach(name -> {
                    var known = names.table(name);
                    String key = known.map(t -> "id:" + t.id()).orElse("name:" + FactModel.norm(name));
                    ImpactTable current = tables.get(key);
                    List<FactKind> kinds = new ArrayList<>(current == null ? List.of() : current.facts());
                    if (!kinds.contains(e.getKey())) {
                        kinds.add(e.getKey());
                    }
                    tables.put(key, new ImpactTable(known.map(SchemaNames.Table::id).orElse(null),
                            known.map(SchemaNames.Table::name).orElse(name), known.isPresent(), kinds));
                }));
        List<Long> ids = tables.values().stream().filter(ImpactTable::known).map(ImpactTable::id).toList();
        boolean truncated = ids.size() > MAX_IMPACT_TABLES;
        Map<String, NodeView> datasets = new LinkedHashMap<>();
        Map<String, NodeView> reports = new LinkedHashMap<>();
        Map<String, NodeView> dashboards = new LinkedHashMap<>();
        for (Long id : ids.stream().limit(MAX_IMPACT_TABLES).toList()) {
            ImpactResult result = lineage.impact(user, ObjectType.TABLE, id, true);
            result.datasets().forEach(n -> datasets.putIfAbsent(n.uid(), n));
            result.reports().forEach(n -> reports.putIfAbsent(n.uid(), n));
            result.dashboards().forEach(n -> dashboards.putIfAbsent(n.uid(), n));
            truncated |= result.truncated();
        }
        List<ImpactTerm> terms = ids.isEmpty() ? List.of() : jdbc.sql("""
                        select distinct g.id, g.key, g.name, g.status from glossary_term g
                        where g.id in (select m.term_id from glossary_term_mapping m
                                       where (m.target_type = 'TABLE' and m.catalog_id in (:ids))
                                          or (m.target_type = 'COLUMN' and m.catalog_id in
                                              (select c.id from bi_column c where c.table_id in (:ids))))
                           or g.id in (select r.term_id from glossary_term_rule r where r.table_id in (:ids))
                        order by g.name limit 200""")
                .param("ids", ids)
                .query((rs, i) -> new ImpactTerm(rs.getLong("id"), rs.getString("key"), rs.getString("name"),
                        rs.getString("status")))
                .list();
        return new DocumentImpact(List.copyOf(tables.values()), List.copyOf(datasets.values()),
                List.copyOf(reports.values()), List.copyOf(dashboards.values()), terms, truncated);
    }

    // ---- rows ----------------------------------------------------------------------------------------------------

    private static final String VIEW = """
            select d.*, s.name as schema_name,
                   (select count(*) from knowledge_document_fact f where f.document_id = d.id and f.status = 'PENDING')
                       as pending,
                   (select count(*) from knowledge_document_fact f where f.document_id = d.id and f.status = 'APPROVED')
                       as approved,
                   (select count(*) from knowledge_document_fact f where f.document_id = d.id and f.status = 'REJECTED')
                       as rejected
            from knowledge_document d join bi_schema s on s.id = d.schema_id""";

    private static final String FACT = """
            select f.*, f.payload::text as payload_text, t.name as table_name,
                   case f.kind when 'TABLE' then coalesce(t.ai_description, t.db_comment)
                               when 'COLUMN' then coalesce(c.ai_description, c.db_comment) end as current_text
            from knowledge_document_fact f
            left join bi_table t on t.id = f.table_id
            left join bi_column c on c.id = f.column_id""";

    private DocumentView view(ResultSet rs, int i) throws SQLException {
        return new DocumentView(rs.getLong("id"), rs.getLong("schema_id"), rs.getString("schema_name"),
                rs.getString("title"), Kind.valueOf(rs.getString("kind")), rs.getString("file_name"),
                rs.getString("content_type"), rs.getLong("size_bytes"), (Integer) rs.getObject("pages"),
                rs.getInt("chars"), rs.getInt("chunks"), rs.getString("read_status"), rs.getInt("read_calls"),
                rs.getInt("read_tokens"), rs.getInt("read_chunks"), rs.getInt("facts_found"),
                rs.getInt("facts_dropped"), rs.getString("read_error"), rs.getString("read_by"),
                rs.getObject("read_started_at", OffsetDateTime.class),
                rs.getObject("read_finished_at", OffsetDateTime.class), rs.getString("uploaded_by"),
                rs.getObject("uploaded_at", OffsetDateTime.class), rs.getInt("pending"), rs.getInt("approved"),
                rs.getInt("rejected"));
    }

    private FactView factRow(ResultSet rs, int i) throws SQLException {
        return new FactView(rs.getLong("id"), rs.getLong("document_id"), FactKind.valueOf(rs.getString("kind")),
                FactStatus.valueOf(rs.getString("status")), json.readTree(rs.getString("payload_text")),
                rs.getInt("chunk_idx"), (Integer) rs.getObject("page"), rs.getString("quote"),
                (Long) rs.getObject("table_id"), rs.getString("table_name"), (Long) rs.getObject("column_id"),
                rs.getString("current_text"), rs.getString("problem"), rs.getString("applied_ref"),
                rs.getString("decided_by"), rs.getObject("decided_at", OffsetDateTime.class), rs.getString("note"));
    }

    static ApiException notFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "Document not found");
    }

    static String baseName(String name) {
        if (name == null || name.isBlank()) {
            return "document";
        }
        String clean = name.replace('\\', '/');
        return clean.substring(clean.lastIndexOf('/') + 1).replaceAll("[\\p{Cntrl}]", "").strip();
    }

    static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
