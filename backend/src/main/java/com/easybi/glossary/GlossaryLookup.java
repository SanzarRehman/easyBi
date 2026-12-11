package com.easybi.glossary;

import com.easybi.glossary.GlossaryApi.TargetType;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * What consumers (catalog search, Ask) learn from the glossary: APPROVED terms only (SEM-14), found by their name
 * or a synonym appearing as a phrase in a text, with their mapped objects resolved against the current catalog.
 */
@Component
public class GlossaryLookup {

    /** A mapped object of a matched term. Catalog targets are always ACTIVE; columns carry their table. */
    public record Target(TargetType type, Long tableId, Long columnId, String columnName, Long datasetId,
                         String field, String label) {
    }

    /** An approved term found in a text, with what matched ({@code matched}: its name or a synonym). */
    public record MatchedTerm(long id, String key, String name, String definition, String matched,
                              List<String> synonyms, List<Target> targets) {
    }

    /**
     * Hints for Ask: the matched terms (at most {@code easybi.glossary.ask.max-terms}), the tables, columns
     * (per table) and datasets they map to, and the glossary data for the prompt, bounded in characters.
     */
    public record AskHints(List<MatchedTerm> terms, Set<Long> tableIds, Map<Long, Set<String>> columnsByTable,
                           Set<Long> datasetIds, List<Map<String, Object>> promptData) {

        public static final AskHints NONE = new AskHints(List.of(), Set.of(), Map.of(), Set.of(), List.of());

        public boolean isEmpty() {
            return terms.isEmpty();
        }

        public Set<String> columnsOf(long tableId) {
            return columnsByTable.getOrDefault(tableId, Set.of());
        }
    }

    static final int MAX_TARGETS_IN_PROMPT = 10;
    static final int MAX_SYNONYMS_IN_PROMPT = 10;

    private final JdbcClient jdbc;
    private final GlossaryProperties.Ask ask;

    public GlossaryLookup(JdbcClient jdbc, GlossaryProperties properties) {
        this.jdbc = jdbc;
        this.ask = properties.ask();
    }

    /**
     * Approved terms whose name or a synonym occurs in {@code text} as whole words (a plural "s"/"es" is
     * tolerated), longest phrase first.
     */
    public List<MatchedTerm> approvedTermsIn(String text, int max) {
        String normalized = GlossaryText.normalize(text);
        if (normalized.isEmpty() || max <= 0) {
            return List.of();
        }
        Map<Long, String> matched = new LinkedHashMap<>();
        jdbc.sql("""
                        with phrases as (
                            select t.id as term_id, t.name as phrase, 0 as kind from glossary_term t
                            where t.status = 'APPROVED'
                            union all
                            select s.term_id, s.synonym, 1 from glossary_synonym s
                            join glossary_term t on t.id = s.term_id and t.status = 'APPROVED'),
                        normalized as (
                            select term_id, phrase, kind,
                                   trim(regexp_replace(lower(phrase), '[^[:alnum:]]+', ' ', 'g')) as p
                            from phrases)
                        select distinct on (term_id) term_id, phrase, length(p) as len
                        from normalized
                        where p <> '' and (strpos(:text, ' ' || p || ' ') > 0 or strpos(:text, ' ' || p || 's ') > 0
                                           or strpos(:text, ' ' || p || 'es ') > 0)
                        order by term_id, length(p) desc, kind""")
                .param("text", " " + normalized + " ")
                .query((rs, i) -> new Object[] {rs.getLong("term_id"), rs.getString("phrase"), rs.getInt("len")})
                .list().stream()
                .sorted((a, b) -> Integer.compare((int) b[2], (int) a[2]))
                .limit(max)
                .forEach(r -> matched.put((Long) r[0], (String) r[1]));
        if (matched.isEmpty()) {
            return List.of();
        }
        return load(matched);
    }

    private List<MatchedTerm> load(Map<Long, String> matched) {
        Map<Long, List<String>> synonyms = new HashMap<>();
        jdbc.sql("select term_id, synonym from glossary_synonym where term_id in (:ids) order by lower(synonym)")
                .param("ids", matched.keySet())
                .query(rs -> {
                    synonyms.computeIfAbsent(rs.getLong(1), k -> new ArrayList<>()).add(rs.getString(2));
                });
        Map<Long, List<Target>> targets = new HashMap<>();
        jdbc.sql("""
                        select m.term_id, m.target_type, m.dataset_id, m.field_name,
                               tb.id as table_id, ts.name as table_schema, tb.name as table_name,
                               co.id as column_id, co.name as column_name, ct.id as column_table_id,
                               cs.name as column_schema, ct.name as column_table, ds.name as dataset_name
                        from glossary_term_mapping m
                        left join bi_table tb on m.target_type = 'TABLE' and tb.canonical_id = m.canonical_id
                                              and tb.status = 'ACTIVE'
                        left join bi_schema ts on ts.id = tb.schema_id
                        left join bi_column co on m.target_type = 'COLUMN' and co.canonical_id = m.canonical_id
                        left join bi_table ct on ct.id = co.table_id and ct.status = 'ACTIVE'
                        left join bi_schema cs on cs.id = ct.schema_id
                        left join bi_dataset ds on ds.id = m.dataset_id
                        where m.term_id in (:ids)
                        order by m.target_type, m.target_key""")
                .param("ids", matched.keySet())
                .query(rs -> {
                    TargetType type = TargetType.valueOf(rs.getString("target_type"));
                    Target target = switch (type) {
                        case TABLE -> rs.getObject("table_id") == null ? null : new Target(type,
                                rs.getLong("table_id"), null, null, null, null,
                                rs.getString("table_schema") + "." + rs.getString("table_name"));
                        case COLUMN -> rs.getObject("column_table_id") == null ? null : new Target(type,
                                rs.getLong("column_table_id"), rs.getLong("column_id"), rs.getString("column_name"),
                                null, null, rs.getString("column_schema") + "." + rs.getString("column_table") + "."
                                + rs.getString("column_name"));
                        case DATASET -> new Target(type, null, null, null, rs.getLong("dataset_id"), null,
                                rs.getString("dataset_name"));
                        case DATASET_FIELD -> new Target(type, null, null, null, rs.getLong("dataset_id"),
                                rs.getString("field_name"), rs.getString("dataset_name") + "."
                                + rs.getString("field_name"));
                    };
                    if (target != null) {
                        targets.computeIfAbsent(rs.getLong("term_id"), k -> new ArrayList<>()).add(target);
                    }
                });
        Map<Long, MatchedTerm> byId = new HashMap<>();
        jdbc.sql("select id, key, name, definition from glossary_term where id in (:ids)")
                .param("ids", matched.keySet())
                .query(rs -> {
                    long id = rs.getLong("id");
                    byId.put(id, new MatchedTerm(id, rs.getString("key"), rs.getString("name"),
                            rs.getString("definition"), matched.get(id), List.copyOf(synonyms.getOrDefault(id,
                            List.of())), List.copyOf(targets.getOrDefault(id, List.of()))));
                });
        List<MatchedTerm> result = new ArrayList<>();
        matched.keySet().forEach(id -> {
            if (byId.containsKey(id)) {
                result.add(byId.get(id));
            }
        });
        return result;
    }

    /** Glossary hints for an Ask question; {@link AskHints#NONE} when no approved term occurs in it. */
    public AskHints forQuestion(String question) {
        List<MatchedTerm> terms = approvedTermsIn(question, ask.maxTerms());
        if (terms.isEmpty()) {
            return AskHints.NONE;
        }
        Set<Long> tables = new LinkedHashSet<>();
        Map<Long, Set<String>> columns = new HashMap<>();
        Set<Long> datasets = new LinkedHashSet<>();
        for (MatchedTerm term : terms) {
            for (Target t : term.targets()) {
                switch (t.type()) {
                    case TABLE -> tables.add(t.tableId());
                    case COLUMN -> {
                        tables.add(t.tableId());
                        columns.computeIfAbsent(t.tableId(), k -> new HashSet<>()).add(t.columnName());
                    }
                    default -> datasets.add(t.datasetId());
                }
            }
        }
        return new AskHints(terms, Set.copyOf(tables), Map.copyOf(columns), Set.copyOf(datasets),
                promptData(terms));
    }

    /**
     * The terms as prompt data: definitions capped at {@code max-definition-chars}; terms are added while the total
     * stays within {@code max-context-chars} (the first one always, shortened if need be).
     */
    List<Map<String, Object>> promptData(List<MatchedTerm> terms) {
        List<Map<String, Object>> data = new ArrayList<>();
        int used = 0;
        for (MatchedTerm term : terms) {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("term", term.name());
            entry.put("definition", cap(term.definition(), ask.maxDefinitionChars()));
            if (!term.synonyms().isEmpty()) {
                entry.put("synonyms", term.synonyms().stream().limit(MAX_SYNONYMS_IN_PROMPT).toList());
            }
            List<String> mapped = term.targets().stream().map(Target::label).limit(MAX_TARGETS_IN_PROMPT).toList();
            if (!mapped.isEmpty()) {
                entry.put("mappedTo", mapped);
            }
            int size = entry.toString().length();
            if (used + size > ask.maxContextChars()) {
                if (data.isEmpty()) {
                    entry.put("definition", cap(term.definition(), Math.max(50, ask.maxContextChars() / 2)));
                    entry.remove("mappedTo");
                    data.add(entry);
                }
                break;
            }
            used += size;
            data.add(entry);
        }
        return data;
    }

    private static String cap(String text, int max) {
        return text.length() <= max ? text : text.substring(0, max) + "…";
    }
}
