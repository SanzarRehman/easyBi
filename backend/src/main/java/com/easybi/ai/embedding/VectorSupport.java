package com.easybi.ai.embedding;

import com.easybi.ai.embedding.EmbeddingProperties.IndexType;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * pgvector in the platform database: whether it is there, how vectors are written in SQL, and the per-dimension
 * vector index. Vectors are stored in an untyped {@code vector} column; search and index use the same cast to
 * {@code vector(n)} (up to 2,000 dimensions) or {@code halfvec(n)} (up to 4,000), with a partial index per
 * dimension, so models of any size can be used. Larger vectors are searched exactly, without an index.
 */
@Component
public class VectorSupport {

    private static final Logger log = LoggerFactory.getLogger(VectorSupport.class);
    static final int MAX_VECTOR_INDEX = 2000;
    static final int MAX_HALFVEC_INDEX = 4000;

    private final JdbcClient jdbc;
    private volatile Boolean present;

    public VectorSupport(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * True when pgvector is installed and the embedding column exists. When the extension was installed after the
     * migration ran, the column is added now (the table holds no vectors without it).
     */
    public boolean available() {
        Boolean known = present;
        if (known != null) {
            return known;
        }
        synchronized (this) {
            if (present == null) {
                present = detect();
            }
            return present;
        }
    }

    private boolean detect() {
        boolean extension = jdbc.sql("select exists (select 1 from pg_extension where extname = 'vector')")
                .query(Boolean.class).single();
        if (!extension) {
            log.info("pgvector is not installed in the platform database: Ask retrieval stays keyword-only");
            return false;
        }
        boolean column = jdbc.sql("""
                        select exists (select 1 from information_schema.columns
                                       where table_name = 'ai_embedding' and column_name = 'embedding'
                                         and table_schema = current_schema())""")
                .query(Boolean.class).single();
        if (!column) {
            jdbc.sql("delete from ai_embedding").update();
            jdbc.sql("alter table ai_embedding add column embedding vector not null").update();
        }
        return true;
    }

    /** The vector as pgvector text input, e.g. {@code [0.1,-0.2]}. Non-finite values become 0. */
    public static String literal(float[] vector) {
        StringBuilder s = new StringBuilder(vector.length * 10).append('[');
        for (int i = 0; i < vector.length; i++) {
            if (i > 0) {
                s.append(',');
            }
            float v = vector[i];
            s.append(Float.isFinite(v) ? Float.toString(v) : "0");
        }
        return s.append(']').toString();
    }

    /**
     * The typed vector expression used for search and index, e.g. {@code vector(1536)}; {@code vector} (untyped,
     * exact search) above the indexable size. {@code dimension} is an integer, so it is safe in SQL text.
     */
    static String type(int dimension) {
        if (dimension <= MAX_VECTOR_INDEX) {
            return "vector(" + dimension + ")";
        }
        return dimension <= MAX_HALFVEC_INDEX ? "halfvec(" + dimension + ")" : "vector";
    }

    /** {@code embedding::vector(n) <=> cast(:q as vector(n))}: cosine distance to the question vector {@code :q}. */
    static String distance(String column, int dimension) {
        String type = type(dimension);
        return "(" + column + ")::" + type + " <=> cast(:q as " + type + ")";
    }

    static String indexName(int dimension) {
        return "ix_ai_embedding_vec_d" + dimension;
    }

    /** Creates the vector index for this dimension unless it exists or none is wanted (or possible). */
    public boolean ensureIndex(int dimension, IndexType type, int rows) {
        if (type == IndexType.NONE || dimension > MAX_HALFVEC_INDEX || !available()) {
            return false;
        }
        if (indexPresent(dimension)) {
            return true;
        }
        String vectorType = type(dimension);
        String ops = (vectorType.startsWith("halfvec") ? "halfvec" : "vector") + "_cosine_ops";
        String method = type.name().toLowerCase(Locale.ROOT);
        String with = type == IndexType.IVFFLAT ? " with (lists = " + Math.max(1, Math.min(1000, rows / 1000)) + ")"
                : "";
        jdbc.sql("create index if not exists " + indexName(dimension) + " on ai_embedding using " + method
                + " ((embedding::" + vectorType + ") " + ops + ")" + with + " where dimension = " + dimension)
                .update();
        log.info("Created {} vector index for {}-dimensional embeddings", type, dimension);
        return true;
    }

    public boolean indexPresent(int dimension) {
        return jdbc.sql("select exists (select 1 from pg_indexes where indexname = ? and schemaname = current_schema())")
                .param(indexName(dimension)).query(Boolean.class).single();
    }
}
