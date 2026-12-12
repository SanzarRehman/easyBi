package com.easybi.glossary;

import com.easybi.graph.sync.GraphContributor;
import com.easybi.graph.sync.GraphModel.Edge;
import com.easybi.graph.sync.GraphModel.Fragment;
import com.easybi.graph.sync.GraphModel.Node;
import com.easybi.graph.sync.GraphModel.Uids;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The business ontology in the graph: approved terms ({@code BusinessTerm}, with their kind) in their domains
 * ({@code BusinessDomain}, {@code BELONGS_TO_DOMAIN}), the tables and columns they name ({@code HAS_BUSINESS_TERM},
 * from the catalog node to the term), the table a metric or filter is computed on ({@code COMPUTED_ON}) and the
 * relations between terms ({@code HAS}, {@code PART_OF}, {@code IS_A}, {@code ATTRIBUTE_OF}, {@code MEASURES},
 * {@code RELATED_TO}).
 */
@Component
public class GlossaryGraphContributor implements GraphContributor {

    static final String PARTITION = "glossary";

    private final JdbcClient jdbc;

    public GlossaryGraphContributor(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    static String termUid(String key) {
        return "term:" + key;
    }

    static String domainUid(String key) {
        return "domain:" + key;
    }

    @Override
    public String partition() {
        return PARTITION;
    }

    @Override
    public Fragment contribute() {
        List<Node> nodes = new ArrayList<>();
        List<Edge> edges = new ArrayList<>();
        Set<Long> domains = new HashSet<>();
        Map<Long, String> terms = new LinkedHashMap<>();
        jdbc.sql("""
                        select t.id, t.key, t.name, t.certified, r.kind, d.id as domain_id, d.key as domain_key,
                               tb.canonical_id as rule_table
                        from glossary_term t
                        left join glossary_term_rule r on r.term_id = t.id
                        left join bi_table tb on tb.id = r.table_id and tb.status = 'ACTIVE'
                        left join glossary_domain d on d.id = t.domain_id
                        where t.status = 'APPROVED'
                        order by t.id""")
                .query(rs -> {
                    String uid = termUid(rs.getString("key"));
                    terms.put(rs.getLong("id"), uid);
                    Map<String, Object> props = new LinkedHashMap<>();
                    props.put("id", rs.getLong("id"));
                    props.put("name", rs.getString("name"));
                    props.put("type", rs.getString("kind") == null ? "TERM" : rs.getString("kind"));
                    props.put("key", rs.getString("key"));
                    props.put("certified", rs.getBoolean("certified"));
                    nodes.add(new Node(uid, "BusinessTerm", props));
                    if (rs.getString("domain_key") != null) {
                        domains.add(rs.getLong("domain_id"));
                        edges.add(new Edge("BELONGS_TO_DOMAIN", uid, domainUid(rs.getString("domain_key")), null,
                                null));
                    }
                    if (rs.getString("rule_table") != null) {
                        edges.add(new Edge("COMPUTED_ON", uid, Uids.table(rs.getString("rule_table")), null, null));
                    }
                });
        if (!domains.isEmpty()) {
            jdbc.sql("select id, key, name, parent_id from glossary_domain where id in (:ids)").param("ids", domains)
                    .query(rs -> {
                        Map<String, Object> props = new LinkedHashMap<>();
                        props.put("id", rs.getLong("id"));
                        props.put("name", rs.getString("name"));
                        props.put("type", "DOMAIN");
                        nodes.add(new Node(domainUid(rs.getString("key")), "BusinessDomain", props));
                    });
        }
        if (terms.isEmpty()) {
            return new Fragment(nodes, edges);
        }
        jdbc.sql("""
                        select term_id, target_type, canonical_id from glossary_term_mapping
                        where term_id in (:ids) and target_type in ('TABLE', 'COLUMN')""")
                .param("ids", terms.keySet())
                .query(rs -> {
                    String catalog = "TABLE".equals(rs.getString("target_type"))
                            ? Uids.table(rs.getString("canonical_id")) : Uids.column(rs.getString("canonical_id"));
                    edges.add(new Edge("HAS_BUSINESS_TERM", catalog, terms.get(rs.getLong("term_id")), null, null));
                });
        jdbc.sql("""
                        select from_term_id, to_term_id, relation from glossary_term_relation
                        where from_term_id in (:ids) and to_term_id in (:ids)""")
                .param("ids", terms.keySet())
                .query(rs -> {
                    String from = terms.get(rs.getLong("from_term_id"));
                    String to = terms.get(rs.getLong("to_term_id"));
                    edges.add(new Edge(rs.getString("relation"), from, to, from + "|" + rs.getString("relation") + "|"
                            + to, null));
                });
        return new Fragment(nodes, edges);
    }
}
