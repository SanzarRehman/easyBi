package com.easybi.ai.ask;

import com.easybi.ai.embedding.RetrievalProperties;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Hybrid retrieval of catalog tables for a question: reciprocal-rank fusion (RRF) of up to three rankings,
 * <ol>
 *   <li>lexical: full-text over the table search words (which include column names and descriptions) plus trigram
 *       similarity of the table name; any question word may match;</li>
 *   <li>semantic: tables nearest to the question by embedding (their own text, a column, or a glossary term mapped
 *       to them), when embeddings are available;</li>
 *   <li>glossary pins: tables mapped to approved glossary terms named in the question.</li>
 * </ol>
 * A table scores {@code weight / (k + rank)} in each list it is in ({@code easybi.ai.retrieval.*}). The shortlist
 * then prefers the schema of the best table and one table per name, so a catalog with many copies of the same
 * schema still yields a coherent, joinable set.
 */
@Component
public class CatalogRetriever {

    static final int POOL = 80;

    public record Candidate(long id, String schema, String name, String objectType, String comment,
                            String aiDescription, String aiStatus, Long rowEstimate, double score) {
        Candidate withScore(double newScore) {
            return new Candidate(id, schema, name, objectType, comment, aiDescription, aiStatus, rowEstimate,
                    newScore);
        }
    }

    private static final String SELECT_BY_IDS = """
            select t.id, s.name as schema_name, t.name, t.object_type, t.db_comment, t.ai_description,
                   t.ai_status, t.row_estimate, 0.0 as score
            from bi_table t join bi_schema s on s.id = t.schema_id
            where t.id in (:ids) and t.status = 'ACTIVE'
            order by s.name, t.name""";

    private final JdbcClient jdbc;
    private final RetrievalProperties settings;

    public CatalogRetriever(JdbcClient jdbc, RetrievalProperties settings) {
        this.jdbc = jdbc;
        this.settings = settings;
    }

    public List<Candidate> shortlist(List<String> words, int max) {
        return shortlist(words, max, Set.of(), List.of());
    }

    public List<Candidate> shortlist(List<String> words, int max, Set<Long> boosted) {
        return shortlist(words, max, boosted, List.of());
    }

    /**
     * The fused shortlist: {@code words} for the lexical ranking, {@code boosted} tables (mapped to approved
     * glossary terms of the question) as pins, and {@code nearest} (table ids by embedding similarity, best first;
     * empty when embeddings are off).
     */
    public List<Candidate> shortlist(List<String> words, int max, Set<Long> boosted, List<Long> nearest) {
        List<Candidate> pinned = boosted.isEmpty() ? List.of() : byIds(boosted);
        List<Candidate> lexical = words.isEmpty() ? List.of() : lexical(words);
        Map<Long, Candidate> known = new HashMap<>();
        lexical.forEach(c -> known.put(c.id(), c));
        pinned.forEach(c -> known.putIfAbsent(c.id(), c));
        List<Long> semantic = nearest.stream().limit(POOL).toList();
        List<Long> missing = semantic.stream().filter(id -> !known.containsKey(id)).toList();
        if (!missing.isEmpty()) {
            byIds(missing).forEach(c -> known.put(c.id(), c));
        }
        Map<Long, Double> fused = fuse(List.of(
                lexical.stream().map(Candidate::id).toList(),
                semantic.stream().filter(known::containsKey).toList(),
                pinned.stream().map(Candidate::id).toList()),
                new double[] {settings.keywordWeight(), settings.vectorWeight(), settings.glossaryWeight()},
                settings.rrfK());
        List<Candidate> ordered = fused.entrySet().stream()
                .map(e -> known.get(e.getKey()).withScore(e.getValue()))
                .toList();
        return pick(ordered, max);
    }

    /**
     * Reciprocal-rank fusion: each list adds {@code weights[i] / (k + rank)} (rank from 1) to its ids. Returns ids
     * by fused score, best first; ties keep the order in which ids were first seen.
     */
    static Map<Long, Double> fuse(List<List<Long>> rankings, double[] weights, int k) {
        Map<Long, Double> scores = new LinkedHashMap<>();
        for (int list = 0; list < rankings.size(); list++) {
            List<Long> ranking = rankings.get(list);
            Set<Long> seen = new HashSet<>();
            int rank = 0;
            for (Long id : ranking) {
                if (!seen.add(id)) {
                    continue;
                }
                rank++;
                scores.merge(id, weights[list] / (k + rank), Double::sum);
            }
        }
        List<Long> order = new ArrayList<>(scores.keySet());
        order.sort(Comparator.comparing((Long id) -> -scores.get(id)));
        Map<Long, Double> sorted = new LinkedHashMap<>();
        order.forEach(id -> sorted.put(id, scores.get(id)));
        return sorted;
    }

    /** The tables with these ids that are active, with their descriptions (in no particular order). */
    List<Candidate> byIds(java.util.Collection<Long> ids) {
        return jdbc.sql(SELECT_BY_IDS).param("ids", ids).query((rs, i) -> map(rs)).list();
    }

    private List<Candidate> lexical(List<String> words) {
        String tsQuery = words.stream().map(w -> w + ":*").collect(Collectors.joining(" | "));
        String joined = String.join("_", words);
        return jdbc.sql("""
                        select t.id, s.name as schema_name, t.name, t.object_type, t.db_comment, t.ai_description,
                               t.ai_status, t.row_estimate,
                               ts_rank(t.search_vector, q) * 2 + word_similarity(:joined, t.name) as score
                        from bi_table t
                        join bi_schema s on s.id = t.schema_id,
                             to_tsquery('simple', :tsq) q
                        where t.status = 'ACTIVE' and (t.search_vector @@ q or :joined <% t.name)
                        order by score desc, length(t.name), s.name, t.name
                        limit :limit""")
                .param("tsq", tsQuery).param("joined", joined).param("limit", POOL)
                .query((rs, i) -> map(rs)).list();
    }

    /** Best hit's schema first, then the rest, one table per name, in score order. */
    static List<Candidate> pick(List<Candidate> pool, int max) {
        if (pool.isEmpty()) {
            return List.of();
        }
        String home = pool.getFirst().schema();
        List<Candidate> ordered = new ArrayList<>(pool);
        ordered.sort(Comparator.comparing((Candidate c) -> !c.schema().equals(home)));
        Set<String> names = new HashSet<>();
        List<Candidate> picked = new ArrayList<>();
        for (Candidate c : ordered) {
            if (picked.size() >= max) {
                break;
            }
            if (names.add(c.name())) {
                picked.add(c);
            }
        }
        return picked;
    }

    private static Candidate map(ResultSet rs) throws SQLException {
        long rows = rs.getLong("row_estimate");
        Long estimate = rs.wasNull() ? null : rows;
        return new Candidate(rs.getLong("id"), rs.getString("schema_name"), rs.getString("name"),
                rs.getString("object_type"), rs.getString("db_comment"), rs.getString("ai_description"),
                rs.getString("ai_status"), estimate, rs.getDouble("score"));
    }
}
