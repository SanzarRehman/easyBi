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
        if (words.isEmpty()) {
            return List.of();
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
        return pick(pool, max);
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
