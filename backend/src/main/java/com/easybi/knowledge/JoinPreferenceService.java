package com.easybi.knowledge;

import com.easybi.audit.AuditService;
import com.easybi.common.ApiException;
import com.easybi.graph.query.GraphApi.Hop;
import com.easybi.graph.query.GraphApi.JoinPath;
import com.easybi.graph.query.GraphApi.JoinPathResult;
import com.easybi.graph.query.JoinPathService;
import com.easybi.graph.relationship.RelationshipModel.Endpoint;
import com.easybi.graph.relationship.RelationshipModel.Relationship;
import com.easybi.graph.relationship.RelationshipModel.State;
import com.easybi.graph.relationship.RelationshipRepository;
import com.easybi.identity.AppUser;
import com.easybi.knowledge.KnowledgeApi.Ambiguity;
import com.easybi.knowledge.KnowledgeApi.JoinPreference;
import com.easybi.knowledge.KnowledgeApi.PathOption;
import com.easybi.knowledge.KnowledgeApi.PreferPath;
import java.sql.Array;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The join path stewards prefer where two tables join in several equally short verified ways. Ask uses it instead
 * of asking the user, but only while it is still one of the verified paths found; it never adds a path. Stewards
 * see where Ask had to ask (its clarifications) and pick one of the options offered.
 */
@Service
public class JoinPreferenceService {

    private static final int MAX_NOTE = 1000;

    private final JdbcClient jdbc;
    private final RelationshipRepository relationships;
    private final JoinPathService paths;
    private final AuditService audit;
    private final JsonMapper json;

    public JoinPreferenceService(JdbcClient jdbc, RelationshipRepository relationships, JoinPathService paths,
                                 AuditService audit, JsonMapper json) {
        this.jdbc = jdbc;
        this.relationships = relationships;
        this.paths = paths;
        this.audit = audit;
        this.json = json;
    }

    /** The preferred path between two tables (either order) as its sorted relationship ids. */
    public Optional<List<Long>> preferred(long tableA, long tableB) {
        if (tableA == tableB) {
            return Optional.empty();
        }
        return jdbc.sql("select relationship_ids from knowledge_join_preference where table_a = ? and table_b = ?")
                .params(Math.min(tableA, tableB), Math.max(tableA, tableB))
                .query((rs, i) -> ids(rs.getArray(1))).optional();
    }

    /**
     * The path among {@code result}'s equally short ones that stewards prefer, or null. A preference between two
     * tables also rules on longer paths that pass through both: a candidate that links them another way is dropped.
     * A path is picked only when exactly one candidate is left and the preferences dropped the others.
     */
    public JoinPath preferredAmong(JoinPathResult result) {
        if (result == null || !result.found() || !result.ambiguous()) {
            return null;
        }
        List<JoinPath> candidates = all(result);
        Set<Long> tables = new HashSet<>();
        candidates.forEach(p -> tables.addAll(tables(p)));
        return pick(candidates, preferredBetween(tables));
    }

    /** The preferences between any two of {@code tables}: sorted relationship ids by [smaller id, larger id]. */
    public Map<List<Long>, List<Long>> preferredBetween(Set<Long> tables) {
        Map<List<Long>, List<Long>> preferred = new HashMap<>();
        if (tables.isEmpty()) {
            return preferred;
        }
        jdbc.sql("select table_a, table_b, relationship_ids from knowledge_join_preference "
                        + "where table_a in (:ids) and table_b in (:ids)")
                .param("ids", tables)
                .query((rs, i) -> preferred.put(List.of(rs.getLong(1), rs.getLong(2)), ids(rs.getArray(3))))
                .list();
        return preferred;
    }

    /** {@code preferred}: sorted relationship ids by [smaller table id, larger table id]. */
    static JoinPath pick(List<JoinPath> candidates, Map<List<Long>, List<Long>> preferred) {
        List<JoinPath> kept = candidates.stream().filter(p -> agrees(p, preferred)).toList();
        return kept.size() == 1 && kept.size() < candidates.size() ? kept.getFirst() : null;
    }

    private static boolean agrees(JoinPath path, Map<List<Long>, List<Long>> preferred) {
        List<Long> tables = tables(path);
        for (int i = 0; i < tables.size(); i++) {
            for (int j = i + 1; j < tables.size(); j++) {
                List<Long> wanted = preferred.get(List.of(Math.min(tables.get(i), tables.get(j)),
                        Math.max(tables.get(i), tables.get(j))));
                if (wanted != null && !path.hops().subList(i, j).stream().map(Hop::relationshipId).sorted().toList()
                        .equals(wanted)) {
                    return false;
                }
            }
        }
        return true;
    }

    /** The tables a path visits, from its start to its end. */
    static List<Long> tables(JoinPath path) {
        List<Long> tables = new ArrayList<>();
        if (path.hops().isEmpty()) {
            return tables;
        }
        tables.add(path.hops().getFirst().fromTableId());
        path.hops().forEach(h -> tables.add(h.toTableId()));
        return tables;
    }

    public JoinPreference prefer(AppUser user, PreferPath request) {
        if (request == null || request.relationshipIds() == null || request.relationshipIds().isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Give the relationships of the path");
        }
        List<Relationship> rels = new ArrayList<>();
        for (Long id : request.relationshipIds().stream().distinct().toList()) {
            Relationship r = relationships.find(id).orElseThrow(() -> new ApiException(HttpStatus.BAD_REQUEST,
                    "Relationship " + id + " does not exist"));
            if (r.state() != State.VERIFIED || !r.active()) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "Only verified joins can be preferred; "
                        + r.source().table() + " → " + r.target().table() + " is not verified");
            }
            rels.add(r);
        }
        long[] ends = ends(rels);
        JoinPathResult found = paths.find(ends[0], ends[1], false, false);
        List<Long> wanted = rels.stream().map(Relationship::id).sorted().toList();
        boolean offered = found.found() && all(found).stream().anyMatch(p -> sortedIds(p).equals(wanted));
        if (!offered) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Ask would not use this path: it is not one of the "
                    + "shortest verified paths between these tables");
        }
        String note = request.note() == null || request.note().isBlank() ? null
                : request.note().strip().substring(0, Math.min(MAX_NOTE, request.note().strip().length()));
        String description = describe(rels, ends[0]);
        long a = Math.min(ends[0], ends[1]);
        long b = Math.max(ends[0], ends[1]);
        long id = jdbc.sql("""
                        insert into knowledge_join_preference (table_a, table_b, relationship_ids, description, note,
                                                               created_by)
                        values (?, ?, ?, ?, ?, ?)
                        on conflict (table_a, table_b) do update set relationship_ids = excluded.relationship_ids,
                            description = excluded.description, note = excluded.note,
                            created_by = excluded.created_by, created_at = now()
                        returning id""")
                .params(a, b, wanted.toArray(new Long[0]), description, note, user.username())
                .query(Long.class).single();
        audit.record(user.username(), "KNOWLEDGE_JOIN_PATH_PREFERRED", "TABLE", a, Map.of("tableB", b,
                "relationships", wanted, "alternatives", all(found).size()));
        return get(id);
    }

    public void delete(AppUser user, long id) {
        JoinPreference p = get(id);
        jdbc.sql("delete from knowledge_join_preference where id = ?").param(id).update();
        audit.record(user.username(), "KNOWLEDGE_JOIN_PREFERENCE_REMOVED", "TABLE", p.tableA(),
                Map.of("tableB", p.tableB(), "path", p.path().description()));
    }

    public JoinPreference get(long id) {
        return list("p.id = :v", id).stream().findFirst()
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Preference not found"));
    }

    /** Preferences touching a schema (null: all). */
    public List<JoinPreference> list(Long schemaId) {
        return schemaId == null ? list("true", null)
                : list("(ta.schema_id = :v or tb.schema_id = :v)", schemaId);
    }

    private List<JoinPreference> list(String where, Long value) {
        List<JoinPreference> out = new ArrayList<>();
        jdbc.sql("""
                        select p.*, sa.name || '.' || ta.name as a_name, sb.name || '.' || tb.name as b_name,
                               (select count(*) from bi_relationship r where r.id = any(p.relationship_ids)
                                  and r.state = 'VERIFIED') = cardinality(p.relationship_ids) as verified
                        from knowledge_join_preference p
                        join bi_table ta on ta.id = p.table_a join bi_schema sa on sa.id = ta.schema_id
                        join bi_table tb on tb.id = p.table_b join bi_schema sb on sb.id = tb.schema_id
                        where""" + " " + where + " order by a_name, b_name")
                .param("v", value)
                .query(rs -> {
                    out.add(new JoinPreference(rs.getLong("id"), rs.getLong("table_a"), rs.getString("a_name"),
                            rs.getLong("table_b"), rs.getString("b_name"),
                            new PathOption(rs.getString("description"), ids(rs.getArray("relationship_ids"))),
                            rs.getString("note"), rs.getBoolean("verified"), rs.getString("created_by"),
                            rs.getObject("created_at", OffsetDateTime.class)));
                });
        return out;
    }

    // ---- Where Ask asked -----------------------------------------------------------------------------------------

    private record Asked(String prompt, List<PathOption> options, Integer chosen, OffsetDateTime at) {
    }

    /**
     * The join questions Ask asked recently (the latest {@code recent} clarifications), grouped by the paths offered,
     * most asked first; only those touching the schema (null: all).
     */
    public List<Ambiguity> ambiguities(Long schemaId, int recent) {
        Map<String, List<Asked>> groups = new LinkedHashMap<>();
        jdbc.sql("""
                        select prompt, options, paths, chosen, created_at from ask_clarification
                        order by id desc limit ?""")
                .param(Math.max(1, Math.min(recent, 2000)))
                .query(rs -> {
                    JsonNode options = json.readTree(rs.getString("options"));
                    JsonNode pathIds = json.readTree(rs.getString("paths"));
                    List<PathOption> list = new ArrayList<>();
                    for (int i = 0; i < pathIds.size(); i++) {
                        List<Long> ids = new ArrayList<>();
                        pathIds.get(i).forEach(n -> ids.add(n.asLong()));
                        list.add(new PathOption(options.path(i).asString(""), ids));
                    }
                    String key = list.stream().map(o -> o.relationshipIds().stream().sorted().toList().toString())
                            .sorted().toList().toString();
                    groups.computeIfAbsent(key, k -> new ArrayList<>()).add(new Asked(rs.getString("prompt"), list,
                            (Integer) rs.getObject("chosen", Integer.class),
                            rs.getObject("created_at", OffsetDateTime.class)));
                });
        Map<Long, Relationship> cache = new HashMap<>();
        List<Ambiguity> out = new ArrayList<>();
        for (List<Asked> asked : groups.values()) {
            Asked latest = asked.getFirst();
            List<Relationship> first = rels(latest.options().getFirst().relationshipIds(), cache);
            if (first == null || latest.options().size() < 2) {
                continue; // a relationship of the path is gone
            }
            long[] ends;
            try {
                ends = ends(first);
            } catch (ApiException e) {
                continue;
            }
            Endpoint from = endpoint(first, ends[0]);
            Endpoint to = endpoint(first, ends[1]);
            if (schemaId != null && !inSchema(schemaId, ends[0]) && !inSchema(schemaId, ends[1])) {
                continue;
            }
            List<Integer> chosen = new ArrayList<>();
            latest.options().forEach(o -> chosen.add(0));
            for (Asked a : asked) {
                if (a.chosen() != null && a.chosen() < chosen.size()) {
                    chosen.set(a.chosen(), chosen.get(a.chosen()) + 1);
                }
            }
            Long preferenceId = null;
            Integer preferred = null;
            Optional<JoinPreference> pref = list("p.table_a = :v", Math.min(ends[0], ends[1])).stream()
                    .filter(p -> p.tableB() == Math.max(ends[0], ends[1])).findFirst();
            if (pref.isPresent()) {
                preferenceId = pref.get().id();
                List<Long> wanted = pref.get().path().relationshipIds().stream().sorted().toList();
                for (int i = 0; i < latest.options().size(); i++) {
                    if (latest.options().get(i).relationshipIds().stream().sorted().toList().equals(wanted)) {
                        preferred = i;
                    }
                }
            }
            out.add(new Ambiguity(ends[0], from.schema() + "." + from.table(), ends[1],
                    to.schema() + "." + to.table(), latest.prompt(), latest.options(), chosen, asked.size(),
                    latest.at(), preferenceId, preferred));
        }
        out.sort((x, y) -> Integer.compare(y.asked(), x.asked()));
        return out;
    }

    private boolean inSchema(long schemaId, long tableId) {
        return jdbc.sql("select count(*) from bi_table where id = ? and schema_id = ?").params(tableId, schemaId)
                .query(Long.class).single() > 0;
    }

    private List<Relationship> rels(List<Long> ids, Map<Long, Relationship> cache) {
        List<Relationship> out = new ArrayList<>();
        for (Long id : ids) {
            Relationship r = cache.computeIfAbsent(id, k -> relationships.find(k).orElse(null));
            if (r == null) {
                return null;
            }
            out.add(r);
        }
        return out;
    }

    // ---- Paths ---------------------------------------------------------------------------------------------------

    /** The two end tables of a simple path of relationships (each table once, ends once); 400 otherwise. */
    static long[] ends(List<Relationship> rels) {
        Map<Long, Integer> degree = new LinkedHashMap<>();
        for (Relationship r : rels) {
            if (r.source().tableId() == r.target().tableId()) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "A path cannot join a table to itself");
            }
            degree.merge(r.source().tableId(), 1, Integer::sum);
            degree.merge(r.target().tableId(), 1, Integer::sum);
        }
        List<Long> ends = degree.entrySet().stream().filter(e -> e.getValue() == 1).map(Map.Entry::getKey).toList();
        boolean simple = degree.values().stream().allMatch(d -> d <= 2) && degree.size() == rels.size() + 1;
        if (ends.size() != 2 || !simple) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "These relationships do not form one path between two "
                    + "tables");
        }
        return new long[] {ends.get(0), ends.get(1)};
    }

    /** The path in words from {@code start}: {@code s.a.x → s.b.y, then s.b.z → s.c.w}. */
    static String describe(List<Relationship> rels, long start) {
        List<Relationship> left = new ArrayList<>(rels);
        List<String> steps = new ArrayList<>();
        long at = start;
        while (!left.isEmpty()) {
            Relationship next = null;
            for (Relationship r : left) {
                if (r.source().tableId() == at || r.target().tableId() == at) {
                    next = r;
                    break;
                }
            }
            if (next == null) {
                break;
            }
            left.remove(next);
            boolean forward = next.source().tableId() == at;
            Endpoint from = forward ? next.source() : next.target();
            Endpoint to = forward ? next.target() : next.source();
            steps.add(name(from) + " → " + name(to));
            at = to.tableId();
        }
        return String.join(", then ", steps);
    }

    private static String name(Endpoint e) {
        return e.schema() + "." + e.table() + "." + String.join("+", e.columns());
    }

    private static Endpoint endpoint(List<Relationship> rels, long tableId) {
        for (Relationship r : rels) {
            if (r.source().tableId() == tableId) {
                return r.source();
            }
            if (r.target().tableId() == tableId) {
                return r.target();
            }
        }
        throw new IllegalStateException("Table " + tableId + " is not on the path");
    }

    static List<JoinPath> all(JoinPathResult result) {
        List<JoinPath> all = new ArrayList<>();
        if (result.path() != null) {
            all.add(result.path());
        }
        all.addAll(result.alternatives() == null ? List.of() : result.alternatives());
        return all;
    }

    static List<Long> sortedIds(JoinPath path) {
        return path.hops().stream().map(Hop::relationshipId).sorted().toList();
    }

    private static List<Long> ids(Array array) throws SQLException {
        List<Long> ids = new ArrayList<>();
        for (Object o : (Object[]) array.getArray()) {
            ids.add(((Number) o).longValue());
        }
        return ids.stream().sorted().toList();
    }
}
