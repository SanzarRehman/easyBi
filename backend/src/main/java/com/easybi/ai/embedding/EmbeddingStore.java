package com.easybi.ai.embedding;

import com.easybi.ai.embedding.EmbeddingDocuments.Document;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Stored embeddings: one row per object and model, with the dimension and the hash of the embedded text. */
@Component
public class EmbeddingStore {

    /** What is stored for an object under the current model. */
    public record Stored(String hash, int dimension) {
    }

    private final JdbcClient jdbc;

    public EmbeddingStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Map<String, Stored> existing(String model) {
        Map<String, Stored> stored = new HashMap<>();
        jdbc.sql("select object_key, content_hash, dimension from ai_embedding where model = ?").param(model)
                .query(rs -> {
                    stored.put(rs.getString(1), new Stored(rs.getString(2), rs.getInt(3)));
                });
        return stored;
    }

    public void save(Document document, String model, float[] vector) {
        jdbc.sql("""
                        insert into ai_embedding (object_key, object_type, table_id, term_id, dataset_id, model,
                                                  dimension, content_hash, embedding)
                        values (:key, :type, :tableId, :termId, :datasetId, :model, :dimension, :hash,
                                cast(:vector as vector))
                        on conflict (object_key, model) do update set
                            object_type = excluded.object_type, table_id = excluded.table_id,
                            term_id = excluded.term_id, dataset_id = excluded.dataset_id,
                            dimension = excluded.dimension, content_hash = excluded.content_hash,
                            embedding = excluded.embedding, embedded_at = now()""")
                .param("key", document.key()).param("type", document.type().name())
                .param("tableId", document.tableId()).param("termId", document.termId())
                .param("datasetId", document.datasetId()).param("model", model)
                .param("dimension", vector.length).param("hash", document.hash())
                .param("vector", VectorSupport.literal(vector))
                .update();
    }

    /** Removes the current model's rows for objects that no longer exist or left the scope. */
    public int removeExcept(String model, Set<String> keep) {
        List<String> stale = existing(model).keySet().stream().filter(k -> !keep.contains(k)).toList();
        int removed = 0;
        for (int i = 0; i < stale.size(); i += 500) {
            removed += jdbc.sql("delete from ai_embedding where model = :model and object_key in (:keys)")
                    .param("model", model).param("keys", stale.subList(i, Math.min(stale.size(), i + 500)))
                    .update();
        }
        return removed;
    }

    /** Removes the rows of every other model: they cannot be compared with questions embedded by this one. */
    public int removeOtherModels(String model) {
        return jdbc.sql("delete from ai_embedding where model <> ?").param(model).update();
    }

    /** Embedded objects per type under the model. */
    public Map<String, Integer> counts(String model) {
        Map<String, Integer> counts = new HashMap<>();
        if (model == null) {
            return counts;
        }
        jdbc.sql("select object_type, count(*) from ai_embedding where model = ? group by object_type").param(model)
                .query(rs -> {
                    counts.put(rs.getString(1), rs.getInt(2));
                });
        return counts;
    }

    /** Models other than {@code model} with stored rows: they are never searched, and a rebuild removes them. */
    public List<String> otherModels(String model) {
        if (model == null) {
            return jdbc.sql("select distinct model from ai_embedding order by model").query(String.class).list();
        }
        return jdbc.sql("select distinct model from ai_embedding where model <> ? order by model").param(model)
                .query(String.class).list();
    }

    /** The most common dimension stored under the model, or null when nothing is stored. */
    public Integer dimension(String model) {
        if (model == null) {
            return null;
        }
        return jdbc.sql("""
                        select dimension from ai_embedding where model = ? group by dimension
                        order by count(*) desc limit 1""")
                .param(model).query(Integer.class).optional().orElse(null);
    }
}
