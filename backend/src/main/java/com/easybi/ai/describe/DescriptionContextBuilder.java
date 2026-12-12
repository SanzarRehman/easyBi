package com.easybi.ai.describe;

import com.easybi.ai.describe.DescriptionContext.Link;
import com.easybi.ai.describe.DescriptionContext.ProfileFacts;
import com.easybi.ai.describe.DescriptionContext.Term;
import com.easybi.graph.relationship.RelationshipModel.Endpoint;
import com.easybi.graph.relationship.RelationshipModel.Relationship;
import com.easybi.graph.relationship.RelationshipModel.State;
import com.easybi.graph.relationship.RelationshipRepository;
import com.easybi.graph.relationship.RelationshipRepository.Filter;
import com.easybi.knowledge.KnowledgeLookup;
import com.easybi.knowledge.KnowledgeModel.TableKnowledge;
import com.easybi.profile.ProfileService;
import com.easybi.profile.ProfileService.ColumnProfile;
import com.easybi.profile.ProfileService.TableProfile;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Gathers the {@link DescriptionContext} of a table. Statistics without values (null share, distinct count) are
 * always given. Values (min, max, top values) only when sample values are switched on, never for columns under a
 * column policy, and never for tables with a row policy: profiles read every row, and the description is shown to
 * users the row policy limits.
 */
@Component
public class DescriptionContextBuilder {

    private static final Logger log = LoggerFactory.getLogger(DescriptionContextBuilder.class);
    static final int MAX_LINKS = 20;
    static final int MAX_TOP_VALUES = 12;
    static final int NEIGHBOUR_TEXT = 160;

    private final JdbcClient jdbc;
    private final ProfileService profiles;
    private final RelationshipRepository relationships;
    private final KnowledgeLookup knowledge;

    public DescriptionContextBuilder(JdbcClient jdbc, ProfileService profiles, RelationshipRepository relationships,
                                     KnowledgeLookup knowledge) {
        this.jdbc = jdbc;
        this.profiles = profiles;
        this.relationships = relationships;
        this.knowledge = knowledge;
    }

    public DescriptionContext build(long tableId, String canonicalId, Map<String, List<String>> samples,
                                    boolean includeValues) {
        boolean values = includeValues && !hasRowPolicy(canonicalId);
        Optional<TableProfile> profile = profile(tableId);
        Map<String, ProfileFacts> facts = new LinkedHashMap<>();
        profile.ifPresent(p -> p.columns().forEach(c -> facts.put(c.column(), facts(c, values))));
        return new DescriptionContext(values ? samples : Map.of(), facts,
                profile.map(p -> p.sampleRows() == 0).orElse(null), links(tableId), knownColumns(tableId),
                terms(canonicalId));
    }

    private Optional<TableProfile> profile(long tableId) {
        try {
            return profiles.stored(tableId);
        } catch (RuntimeException e) {
            log.warn("Profile of table {} unavailable: {}", tableId, e.getMessage());
            return Optional.empty();
        }
    }

    static ProfileFacts facts(ColumnProfile c, boolean values) {
        boolean withheld = c.notes().contains("POLICY") || !values;
        Long distinct = c.distinctCount() != null ? c.distinctCount() : c.distinctEstimate();
        return new ProfileFacts(c.nullPct(), distinct, withheld ? null : c.min(), withheld ? null : c.max(),
                withheld || c.topValues() == null ? null
                        : c.topValues().stream().limit(MAX_TOP_VALUES).toList());
    }

    private boolean hasRowPolicy(String canonicalId) {
        return jdbc.sql("select exists (select 1 from row_policy where table_canonical_id = ? and enabled)")
                .param(canonicalId).query(Boolean.class).single();
    }

    /** Verified and not-yet-reviewed joins (rejected ones never), with what the other table is. */
    private List<Link> links(long tableId) {
        List<Relationship> found = relationships.list(new Filter(null, null, tableId, null, null, null, false), 0,
                MAX_LINKS * 2).stream()
                .filter(r -> r.state() == State.VERIFIED || r.state() == State.PENDING_REVIEW)
                .limit(MAX_LINKS).toList();
        Set<Long> others = new LinkedHashSet<>();
        found.forEach(r -> others.add(other(r, tableId).tableId()));
        Map<Long, TableKnowledge> about = knowledge.tables(others);
        List<Link> links = new ArrayList<>();
        for (Relationship r : found) {
            boolean outgoing = r.source().tableId() == tableId;
            Endpoint self = outgoing ? r.source() : r.target();
            Endpoint other = other(r, tableId);
            TableKnowledge k = about.get(other.tableId());
            links.add(new Link(other.schema() + "." + other.table(), String.join("+", self.columns()) + " = "
                    + other.table() + "." + String.join("+", other.columns()), r.state() == State.VERIFIED,
                    k == null || k.kind() == null ? null : k.kind().name(),
                    k == null || k.description() == null ? null : DescriptionService.cap(k.description(),
                            NEIGHBOUR_TEXT)));
        }
        return links;
    }

    private static Endpoint other(Relationship r, long tableId) {
        return r.source().tableId() == tableId ? r.target() : r.source();
    }

    /**
     * For each column of the table, the most common reviewed description (database comment, or approved AI text)
     * of a column with the same name in another table of the same schema.
     */
    private Map<String, String> knownColumns(long tableId) {
        Map<String, String> known = new LinkedHashMap<>();
        jdbc.sql("""
                        select c.name, d.text, count(*) as n
                        from bi_column c join bi_table t on t.id = c.table_id
                        cross join lateral (select coalesce(nullif(btrim(c.db_comment), ''),
                                case when c.ai_status = 'APPROVED' then c.ai_description end) as text) d
                        where t.schema_id = (select schema_id from bi_table where id = :id) and t.id <> :id
                          and t.status = 'ACTIVE' and d.text is not null
                          and c.name in (select name from bi_column where table_id = :id)
                        group by c.name, d.text order by c.name, n desc""")
                .param("id", tableId)
                .query(rs -> {
                    known.putIfAbsent(rs.getString("name"), DescriptionService.cap(rs.getString("text"), 200));
                });
        return known;
    }

    /** Approved glossary terms mapped to the table or one of its columns. */
    private List<Term> terms(String canonicalId) {
        return jdbc.sql("""
                        select g.name, g.definition, m.target_type, co.name as column_name
                        from glossary_term_mapping m join glossary_term g on g.id = m.term_id
                        left join bi_column co on m.target_type = 'COLUMN' and co.canonical_id = m.canonical_id
                        left join bi_table ct on ct.id = co.table_id
                        where g.status = 'APPROVED'
                          and ((m.target_type = 'TABLE' and m.canonical_id = :table)
                               or (m.target_type = 'COLUMN' and ct.canonical_id = :table))
                        order by g.name limit 30""")
                .param("table", canonicalId)
                .query((rs, i) -> new Term(rs.getString("name"),
                        rs.getString("definition") == null ? null : DescriptionService.cap(rs.getString("definition"),
                                300), rs.getString("column_name")))
                .list();
    }
}
