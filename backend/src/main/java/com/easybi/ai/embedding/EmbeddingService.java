package com.easybi.ai.embedding;

import com.easybi.ai.AiGateway;
import com.easybi.ai.embedding.EmbeddingApi.ObjectCount;
import com.easybi.ai.embedding.EmbeddingApi.Status;
import com.easybi.ai.provider.EmbeddingTask;
import com.easybi.common.ApiException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * Embedding search for Ask: embeds a question and finds the nearest catalog tables and datasets. Everything here
 * degrades to "no vector results": without a model, without pgvector, before anything is embedded, or when the
 * embeddings call fails, Ask simply uses keyword retrieval.
 */
@Service
public class EmbeddingService {

    private static final Logger log = LoggerFactory.getLogger(EmbeddingService.class);

    /** A question embedded with {@code model}. */
    public record QuestionVector(String model, float[] vector) {
        public int dimension() {
            return vector.length;
        }
    }

    private final AiGateway ai;
    private final VectorSupport vectors;
    private final EmbeddingStore store;
    private final EmbeddingDocuments documents;
    private final EmbeddingJobService jobs;
    private final EmbeddingProperties properties;
    private final RetrievalProperties retrieval;
    private final JdbcClient jdbc;

    public EmbeddingService(AiGateway ai, VectorSupport vectors, EmbeddingStore store, EmbeddingDocuments documents,
                            EmbeddingJobService jobs, EmbeddingProperties properties, RetrievalProperties retrieval,
                            JdbcClient jdbc) {
        this.ai = ai;
        this.vectors = vectors;
        this.store = store;
        this.documents = documents;
        this.jobs = jobs;
        this.properties = properties;
        this.retrieval = retrieval;
        this.jdbc = jdbc;
    }

    public RetrievalProperties retrieval() {
        return retrieval;
    }

    /** The embedding model in use, or null when embeddings are off. */
    public String model() {
        return ai.embeddingsConfigured() ? ai.settings().embeddingModel() : null;
    }

    /** Whether questions can be searched by meaning right now (model, pgvector and stored embeddings). */
    public boolean searchable() {
        String model = model();
        return model != null && vectors.available() && store.dimension(model) != null;
    }

    /** The question as a vector, or empty when embedding search is not possible (never an error). */
    public Optional<QuestionVector> embedQuestion(String actor, String question) {
        if (!searchable()) {
            return Optional.empty();
        }
        String model = model();
        try {
            List<float[]> result = ai.embed(actor, List.of(question), EmbeddingTask.QUERY, properties.dimensions(),
                    Map.of("purpose", "question"));
            return Optional.of(new QuestionVector(model, result.getFirst()));
        } catch (ApiException | IllegalStateException e) {
            log.warn("Embedding the question failed ({}); using keyword retrieval only", e.getMessage());
            return Optional.empty();
        }
    }

    /**
     * Active catalog tables nearest to the question, best first: through the table's own text, its columns, or an
     * approved glossary term mapped to it (or to one of its columns).
     */
    public List<Long> nearestTables(QuestionVector q, int pool) {
        int d = q.dimension();
        List<Long[]> hits = jdbc.sql("""
                        select e.table_id, e.term_id, %s as distance
                        from ai_embedding e
                        where e.dimension = %d and e.model = :model
                          and e.object_type in ('TABLE', 'COLUMN', 'GLOSSARY_TERM')
                        order by distance limit :pool"""
                        .formatted(VectorSupport.distance("e.embedding", d), d))
                .param("q", VectorSupport.literal(q.vector())).param("model", q.model()).param("pool", pool)
                .query((rs, i) -> new Long[] {rs.getObject("table_id", Long.class),
                        rs.getObject("term_id", Long.class)})
                .list();
        Set<Long> tables = new LinkedHashSet<>();
        for (Long[] hit : hits) {
            if (hit[0] != null) {
                tables.add(hit[0]);
            } else if (hit[1] != null) {
                tables.addAll(termTables(hit[1]));
            }
        }
        if (tables.isEmpty()) {
            return List.of();
        }
        Set<Long> active = new LinkedHashSet<>(jdbc.sql("select id from bi_table where id in (:ids) and status = 'ACTIVE'")
                .param("ids", tables).query(Long.class).list());
        return tables.stream().filter(active::contains).toList();
    }

    private List<Long> termTables(long termId) {
        return jdbc.sql("""
                        select coalesce(tb.id, co.table_id) from glossary_term_mapping m
                        left join bi_table tb on m.target_type = 'TABLE' and tb.canonical_id = m.canonical_id
                        left join bi_column co on m.target_type = 'COLUMN' and co.canonical_id = m.canonical_id
                        where m.term_id = ? and coalesce(tb.id, co.table_id) is not null
                        order by m.target_type, m.target_key""")
                .param(termId).query(Long.class).list();
    }

    /** Cosine similarity (1 = same meaning) of the question with each dataset: its own text or its best field. */
    public Map<Long, Double> datasetSimilarities(QuestionVector q, Collection<Long> datasetIds) {
        Map<Long, Double> similarities = new LinkedHashMap<>();
        if (datasetIds.isEmpty()) {
            return similarities;
        }
        int d = q.dimension();
        jdbc.sql("""
                        select e.dataset_id, min(%s) as distance from ai_embedding e
                        where e.dimension = %d and e.model = :model and e.dataset_id in (:ids)
                          and e.object_type in ('DATASET', 'DATASET_FIELD')
                        group by e.dataset_id order by distance"""
                        .formatted(VectorSupport.distance("e.embedding", d), d))
                .param("q", VectorSupport.literal(q.vector())).param("model", q.model()).param("ids", datasetIds)
                .query(rs -> {
                    similarities.put(rs.getLong("dataset_id"), 1.0 - rs.getDouble("distance"));
                });
        return similarities;
    }

    public Status status() {
        String reason = null;
        String message;
        boolean pgvector = vectors.available();
        if (!ai.settings().enabled()) {
            reason = "AI_DISABLED";
            message = "The AI assistant is off (easybi.ai.enabled=false): Ask uses keyword retrieval only";
        } else if (ai.settings().embeddingModel() == null) {
            reason = "NO_EMBEDDING_MODEL";
            message = "No embedding model is configured (easybi.ai.embedding-model): Ask uses keyword retrieval only";
        } else if (!ai.embeddingsConfigured()) {
            reason = "PROVIDER_UNSUPPORTED";
            message = "The AI provider cannot embed: Ask uses keyword retrieval only";
        } else if (!pgvector) {
            reason = "PGVECTOR_MISSING";
            message = "The platform database has no pgvector extension: Ask uses keyword retrieval only";
        } else {
            message = "Embeddings are configured";
        }
        String model = ai.settings().enabled() ? ai.settings().embeddingModel() : null;
        Integer dimension = pgvector ? store.dimension(model) : null;
        boolean available = reason == null;
        if (available && dimension == null) {
            reason = "NOT_EMBEDDED";
            message = "Nothing is embedded yet: start a rebuild (POST /api/ai/embeddings/rebuild)";
        }
        boolean hybrid = available && dimension != null;
        if (hybrid) {
            message = "Ask combines keyword search, embedding similarity and glossary terms";
        }
        return new Status(available, hybrid ? "HYBRID" : "KEYWORD_ONLY", reason, message,
                ai.settings().enabled() ? ai.settings().provider().name() : null, model, properties.dimensions(),
                dimension, pgvector, properties.indexType().name(),
                dimension != null && vectors.indexPresent(dimension), properties.scopeSchemas(),
                counts(pgvector ? model : null), jobs.latest(), retrieval.describe());
    }

    /** Objects in scope per type, and how many are embedded under the model. */
    List<ObjectCount> counts(String model) {
        Map<String, Integer> embedded = store.counts(model);
        int[] tables = {0};
        int[] columns = {0};
        jdbc.sql("""
                        select s.name, count(distinct t.id) as tables, count(c.id) as columns
                        from bi_table t join bi_schema s on s.id = t.schema_id
                        left join bi_column c on c.table_id = t.id
                        where t.status = 'ACTIVE' group by s.name""")
                .query(rs -> {
                    if (documents.inScope(rs.getString(1))) {
                        tables[0] += rs.getInt(2);
                        columns[0] += rs.getInt(3);
                    }
                });
        int terms = jdbc.sql("select count(*) from glossary_term where status = 'APPROVED'").query(Integer.class)
                .single();
        int datasets = jdbc.sql("select count(*) from bi_dataset").query(Integer.class).single();
        int fields = jdbc.sql("select (select count(*) from bi_dataset_field) "
                + "+ (select count(*) from bi_dataset_calculated_field)").query(Integer.class).single();
        List<ObjectCount> counts = new ArrayList<>();
        counts.add(new ObjectCount("TABLE", tables[0], embedded.getOrDefault("TABLE", 0)));
        counts.add(new ObjectCount("COLUMN", columns[0], embedded.getOrDefault("COLUMN", 0)));
        counts.add(new ObjectCount("GLOSSARY_TERM", terms, embedded.getOrDefault("GLOSSARY_TERM", 0)));
        counts.add(new ObjectCount("DATASET", datasets, embedded.getOrDefault("DATASET", 0)));
        counts.add(new ObjectCount("DATASET_FIELD", fields, embedded.getOrDefault("DATASET_FIELD", 0)));
        return counts;
    }
}
