package com.easybi.ai.ask;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Lexical retrieval of catalog tables for a question (full-text over the table search words, which include column
 * names and descriptions, plus trigram similarity of the table name). Any question word may match. The shortlist
 * prefers the schema of the best hit and one table per name, so a catalog with many copies of the same schema
 * still yields a coherent, joinable set.
 */
@Component
public class CatalogRetriever {

    static final int POOL = 80;

    public record Candidate(long id, String schema, String name, String objectType, String comment,
                            String aiDescription, String aiStatus, Long rowEstimate, double score) {
    }

    private final JdbcClient jdbc;

    public CatalogRetriever(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public List<Candidate> shortlist(List<String> words, int max) {
        return shortlist(words, max, Set.of());
    }

    /**
     * As {@link #shortlist(List, int)}, with {@code boosted} tables (mapped to approved glossary terms of the
     * question) first, whether or not their words match.
     */
    public List<Candidate> shortlist(List<String> words, int max, Set<Long> boosted) {
        List<Candidate> pinned = boosted.isEmpty() ? List.of() : jdbc.sql("""
                        select t.id, s.name as schema_name, t.name, t.object_type, t.db_comment, t.ai_description,
                               t.ai_status, t.row_estimate, 1000.0 as score
                        from bi_table t join bi_schema s on s.id = t.schema_id
                        where t.id in (:ids) and t.status = 'ACTIVE'
                        order by s.name, t.name""")
                .param("ids", boosted).query((rs, i) -> map(rs)).list();
        if (words.isEmpty()) {
            return pick(pinned, max);
        }
        String tsQuery = words.stream().map(w -> w + ":*").collect(Collectors.joining(" | "));
        String joined = String.join("_", words);
        List<Candidate> pool = jdbc.sql("""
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
        if (pinned.isEmpty()) {
            return pick(pool, max);
        }
        return pinnedFirst(pick(pinned, max), pool, max);
    }

    /** The pinned tables, then the best of the pool (one table per name), up to {@code max}. */
    static List<Candidate> pinnedFirst(List<Candidate> pinned, List<Candidate> pool, int max) {
        List<Candidate> picked = new ArrayList<>(pinned);
        Set<Long> ids = new HashSet<>();
        Set<String> names = new HashSet<>();
        pinned.forEach(c -> {
            ids.add(c.id());
            names.add(c.name());
        });
        for (Candidate c : pick(pool.stream().filter(p -> !ids.contains(p.id())).toList(), max)) {
            if (picked.size() >= max) {
                break;
            }
            if (names.add(c.name())) {
                picked.add(c);
            }
        }
        return picked;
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
