package com.easybi.knowledge.docs;

import com.easybi.ai.AiGateway;
import com.easybi.ai.AiGateway.Feature;
import com.easybi.ai.provider.AiCompletion;
import com.easybi.ai.provider.AiException;
import com.easybi.ai.provider.AiPrompt;
import com.easybi.audit.AuditService;
import com.easybi.common.ApiException;
import com.easybi.glossary.OntologyService;
import com.easybi.identity.AppUser;
import com.easybi.knowledge.KnowledgeProperties;
import com.easybi.knowledge.docs.DocumentApi.DocumentView;
import com.easybi.knowledge.docs.DocumentPrompt.Found;
import com.easybi.knowledge.docs.DocumentPrompt.Parsed;
import com.easybi.knowledge.docs.DocumentText.Chunk;
import com.easybi.knowledge.docs.FactMatcher.Match;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reads a document with the metadata AI channel (feature DOCUMENT_READ): its chunks go to the model a few at a
 * time with the schema's table names and the glossary's term names, and the facts that come back are kept when
 * their quote is found in the document. Each fact is matched to the catalog and checked (formulas compile) so the
 * reviewer sees problems before approving. Reading again replaces the pending facts; decided ones stay, and a fact
 * the document already has (same kind and key) is not added twice.
 */
@Service
public class DocumentReader {

    private static final Logger log = LoggerFactory.getLogger(DocumentReader.class);

    private final JdbcClient jdbc;
    private final DocumentService documents;
    private final AiGateway ai;
    private final OntologyService ontology;
    private final KnowledgeProperties properties;
    private final AuditService audit;
    private final JsonMapper json;
    private final Executor executor;

    public DocumentReader(JdbcClient jdbc, DocumentService documents, AiGateway ai, OntologyService ontology,
                          KnowledgeProperties properties, AuditService audit, JsonMapper json,
                          @Qualifier("applicationTaskExecutor") Executor executor) {
        this.jdbc = jdbc;
        this.documents = documents;
        this.ai = ai;
        this.ontology = ontology;
        this.properties = properties;
        this.audit = audit;
        this.json = json;
        this.executor = executor;
    }

    /** A restart stops a reading half way: say so instead of showing it as running for ever. */
    @EventListener(ApplicationReadyEvent.class)
    public void failInterrupted() {
        jdbc.sql("""
                        update knowledge_document set read_status = 'FAILED', read_finished_at = now(),
                               read_error = 'Stopped by a restart; read the document again'
                        where read_status = 'RUNNING'""").update();
    }

    public DocumentView start(AppUser user, long id) {
        documents.document(id);
        ai.admit(user, Feature.DOCUMENT_READ);
        int claimed = jdbc.sql("""
                        update knowledge_document set read_status = 'RUNNING', read_calls = 0, read_tokens = 0,
                               read_chunks = 0, facts_found = 0, facts_dropped = 0, read_error = null, read_by = ?,
                               read_started_at = now(), read_finished_at = null
                        where id = ? and read_status <> 'RUNNING'""")
                .params(user.username(), id).update();
        if (claimed == 0) {
            throw new ApiException(HttpStatus.CONFLICT, "The document is being read already");
        }
        jdbc.sql("delete from knowledge_document_fact where document_id = ? and status = 'PENDING'").param(id).update();
        audit.record(user.username(), "KNOWLEDGE_DOCUMENT_READ_STARTED", "KNOWLEDGE_DOCUMENT", id, Map.of());
        executor.execute(() -> run(id, user.username()));
        return documents.document(id);
    }

    void run(long id, String actor) {
        DocumentView doc = documents.document(id);
        List<Chunk> chunks = jdbc.sql("""
                        select idx, page, text from knowledge_document_chunk where document_id = ? and idx < ?
                        order by idx""")
                .params(id, properties.documentMaxChunks())
                .query((rs, i) -> new Chunk(rs.getInt("idx"), (Integer) rs.getObject("page"), rs.getString("text")))
                .list();
        SchemaNames names = new SchemaNames(jdbc, doc.schemaId());
        FactMatcher matcher = new FactMatcher(jdbc, names, ontology);
        List<String> terms = jdbc.sql("""
                        select name from glossary_term where status = 'APPROVED' order by name limit ?""")
                .param(DocumentPrompt.MAX_TERMS).query(String.class).list();
        int step = properties.documentChunksPerCall();
        int calls = 0;
        int tokens = 0;
        int done = 0;
        int found = 0;
        int dropped = 0;
        int failedCalls = 0;
        String lastError = null;
        String status = "DONE";
        try {
            for (int from = 0; from < chunks.size(); from += step) {
                List<Chunk> batch = chunks.subList(from, Math.min(chunks.size(), from + step));
                AiPrompt prompt = DocumentPrompt.prompt(doc.title(), doc.kind(), names, terms, batch, json);
                calls++;
                try {
                    AiCompletion completion = ai.complete(actor, Feature.DOCUMENT_READ, prompt, Map.of(
                            "documentId", id, "chunks", batch.getFirst().idx() + "-" + batch.getLast().idx(),
                            "promptVersion", DocumentPrompt.VERSION));
                    tokens += completion.usage().totalTokens() == null ? 0 : completion.usage().totalTokens();
                    Parsed parsed = DocumentPrompt.parse(completion.json(), batch);
                    dropped += parsed.dropped();
                    for (Found f : parsed.facts()) {
                        found += insert(id, f, matcher) ? 1 : 0;
                    }
                } catch (AiException e) {
                    if ("NOT_CONFIGURED".equals(e.reason())) {
                        throw e;
                    }
                    failedCalls++;
                    lastError = e.getMessage();
                }
                done += batch.size();
                progress(id, calls, tokens, done, found, dropped);
            }
            if (calls > 0 && failedCalls == calls) {
                status = "FAILED";
            }
        } catch (RuntimeException e) {
            status = "FAILED";
            lastError = e instanceof ApiException ? e.getMessage() : "Unexpected error while reading";
            log.warn("Reading document {} failed", id, e);
        }
        jdbc.sql("""
                        update knowledge_document set read_status = ?, read_error = ?, read_finished_at = now()
                        where id = ?""")
                .params(status, lastError == null ? null : FactModel.cap(lastError, 1000), id).update();
        audit.record(actor, "KNOWLEDGE_DOCUMENT_READ_FINISHED", "KNOWLEDGE_DOCUMENT", id,
                "DONE".equals(status) ? AuditService.Outcome.SUCCESS : AuditService.Outcome.FAILURE,
                Map.of("calls", calls, "failedCalls", failedCalls, "tokens", tokens, "facts", found,
                        "dropped", dropped));
    }

    private boolean insert(long documentId, Found f, FactMatcher matcher) {
        matcher.canonical(f.kind(), f.fact().payload());
        Match match = matcher.match(f.kind(), f.fact());
        return jdbc.sql("""
                        insert into knowledge_document_fact (document_id, kind, payload, fact_key, chunk_idx, page,
                            quote, table_id, column_id, problem)
                        values (?, ?, cast(? as jsonb), ?, ?, ?, ?, ?, ?, ?)
                        on conflict (document_id, kind, fact_key) do nothing""")
                .params(documentId, f.kind().name(), json.writeValueAsString(f.fact().payload()), f.fact().key(),
                        f.chunk(), f.page(), f.quote(), match.tableId(), match.columnId(),
                        match.problem() == null ? null : FactModel.cap(match.problem(), 1000))
                .update() > 0;
    }

    private void progress(long id, int calls, int tokens, int chunks, int found, int dropped) {
        jdbc.sql("""
                        update knowledge_document set read_calls = ?, read_tokens = ?, read_chunks = ?,
                               facts_found = ?, facts_dropped = ? where id = ?""")
                .params(calls, tokens, chunks, found, dropped, id).update();
    }
}
