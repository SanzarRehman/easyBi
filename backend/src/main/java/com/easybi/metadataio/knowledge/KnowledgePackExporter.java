package com.easybi.metadataio.knowledge;

import com.easybi.ai.learn.LearnApi.ExampleAnswer;
import com.easybi.common.ApiException;
import com.easybi.dataset.DatasetApi.DatasetRequest;
import com.easybi.dataset.DatasetApi.TableRequest;
import com.easybi.identity.AppUser;
import com.easybi.metadataio.CatalogRefs;
import com.easybi.metadataio.ExportFile;
import com.easybi.metadataio.knowledge.KnowledgePack.Column;
import com.easybi.metadataio.knowledge.KnowledgePack.End;
import com.easybi.metadataio.knowledge.KnowledgePack.Example;
import com.easybi.metadataio.knowledge.KnowledgePack.JoinPreference;
import com.easybi.metadataio.knowledge.KnowledgePack.Pack;
import com.easybi.metadataio.knowledge.KnowledgePack.PathJoin;
import com.easybi.metadataio.knowledge.KnowledgePack.ProposedDataset;
import com.easybi.metadataio.knowledge.KnowledgePack.ProposedTable;
import com.easybi.metadataio.knowledge.KnowledgePack.Relationship;
import com.easybi.metadataio.knowledge.KnowledgePack.Schema;
import com.easybi.metadataio.knowledge.KnowledgePack.Table;
import com.easybi.metadataio.knowledge.KnowledgePack.TableRef;
import com.easybi.metadataio.knowledge.KnowledgePack.TermMeaning;
import com.easybi.metadataio.knowledge.KnowledgePack.TermRelation;
import com.easybi.metadataio.knowledge.KnowledgePack.ValueMeaning;
import java.sql.Array;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import com.fasterxml.jackson.annotation.JsonInclude;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * Writes the knowledge pack of one connection (optionally one schema): only reviewed knowledge, see
 * {@link KnowledgePack}.
 */
@Service
public class KnowledgePackExporter {

    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final CatalogRefs refs;

    public KnowledgePackExporter(JdbcClient jdbc, JsonMapper json, CatalogRefs refs) {
        this.jdbc = jdbc;
        // Written without empty values, like bundles, so a pack stays easy to read and edit.
        this.json = json.rebuild().changeDefaultPropertyInclusion(
                inclusion -> inclusion.withValueInclusion(JsonInclude.Include.NON_NULL)).build();
        this.refs = refs;
    }

    /** A table of the pack's scope: its schema and name. */
    private record Named(String schema, String table) {
    }

    public ExportFile export(AppUser user, String connection, String schema, int maxRows) {
        if (connection == null || connection.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Choose the connection to export (connection=<key>)");
        }
        refs.connection(connection).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND,
                "No connection with the key '" + connection + "'"));
        String only = schema == null || schema.isBlank() ? null : schema.trim();
        Map<Long, Named> scope = new LinkedHashMap<>();
        jdbc.sql("""
                        select t.id, s.name as schema_name, t.name from bi_table t join bi_schema s on s.id = t.schema_id
                        where s.source_id = :c and (cast(:s as text) is null or s.name = :s) and t.status = 'ACTIVE'
                        order by s.name, t.name""")
                .param("c", connection).param("s", only)
                .query(rs -> {
                    scope.put(rs.getLong("id"), new Named(rs.getString("schema_name"), rs.getString("name")));
                });
        if (only != null && scope.isEmpty()) {
            throw new ApiException(HttpStatus.NOT_FOUND, "Schema '" + only + "' of " + connection
                    + " has no tables in the catalog");
        }
        List<Schema> schemas = schemas(connection, only);
        List<Table> tables = tables(scope);
        List<Relationship> relationships = relationships(scope);
        List<JoinPreference> preferences = preferences(scope);
        List<TermMeaning> ontology = ontology(scope);
        List<Example> examples = examples(scope);
        int rows = schemas.size() + relationships.size() + preferences.size() + ontology.size() + examples.size()
                + tables.stream().mapToInt(t -> 1 + t.columns().size()).sum();
        ExportFile.checkSize(rows, maxRows);
        Pack pack = new Pack(KnowledgePack.FORMAT, KnowledgePack.VERSION, OffsetDateTime.now(), user.username(),
                connection, schemas, tables, relationships, preferences, ontology, examples);
        Map<String, Integer> counts = new LinkedHashMap<>();
        counts.put("schemas", schemas.size());
        counts.put("tables", tables.size());
        counts.put("columns", tables.stream().mapToInt(t -> t.columns().size()).sum());
        counts.put("relationships", relationships.size());
        counts.put("joinPreferences", preferences.size());
        counts.put("ontology", ontology.size());
        counts.put("examples", examples.size());
        byte[] bytes = json.writer().with(SerializationFeature.INDENT_OUTPUT).writeValueAsBytes(pack);
        String name = "easybi-knowledge-" + connection + (only == null ? "" : "-" + only) + ".json";
        return new ExportFile(name.replaceAll("[^A-Za-z0-9._-]", "_"), ExportFile.JSON, bytes, counts);
    }

    private List<Schema> schemas(String connection, String only) {
        return jdbc.sql("""
                        select s.name, coalesce(k.ai_use, 'DRAFTS') as ai_use from bi_schema s
                        left join knowledge_schema_setting k on k.schema_id = s.id
                        where s.source_id = :c and (cast(:s as text) is null or s.name = :s) and s.status = 'ACTIVE'
                          and exists (select 1 from bi_table t where t.schema_id = s.id and t.status = 'ACTIVE')
                        order by s.name""")
                .param("c", connection).param("s", only)
                .query((rs, i) -> new Schema(rs.getString("name"), rs.getString("ai_use"))).list();
    }

    private List<Table> tables(Map<Long, Named> scope) {
        if (scope.isEmpty()) {
            return List.of();
        }
        Map<Long, List<Column>> columns = new HashMap<>();
        jdbc.sql("""
                        select c.table_id, c.name, c.ai_description, c.ai_role, c.ai_unit, c.ai_values::text as vals
                        from bi_column c where c.table_id in (:ids) and c.ai_status = 'APPROVED' order by c.ordinal""")
                .param("ids", scope.keySet())
                .query(rs -> {
                    columns.computeIfAbsent(rs.getLong("table_id"), k -> new ArrayList<>()).add(new Column(
                            rs.getString("name"), rs.getString("ai_description"), rs.getString("ai_role"),
                            rs.getString("ai_unit"), values(rs.getString("vals"))));
                });
        List<Table> tables = new ArrayList<>();
        jdbc.sql("""
                        select id, ai_status, ai_description, ai_kind, ai_grain from bi_table where id in (:ids)
                        order by id""")
                .param("ids", scope.keySet())
                .query(rs -> {
                    long id = rs.getLong("id");
                    boolean approved = "APPROVED".equals(rs.getString("ai_status"));
                    List<Column> cols = columns.getOrDefault(id, List.of());
                    if (approved || !cols.isEmpty()) {
                        Named n = scope.get(id);
                        tables.add(new Table(n.schema(), n.table(), approved ? rs.getString("ai_description") : null,
                                approved ? rs.getString("ai_kind") : null, approved ? rs.getString("ai_grain") : null,
                                cols));
                    }
                });
        tables.sort((a, b) -> (a.schema() + "." + a.table()).compareTo(b.schema() + "." + b.table()));
        return tables;
    }

    private List<ValueMeaning> values(String text) {
        if (text == null) {
            return null;
        }
        List<ValueMeaning> values = json.readValue(text, new TypeReference<List<ValueMeaning>>() { });
        return values.isEmpty() ? null : values;
    }

    /** Relationship rows between tables of the scope, keyed by id, as ends. */
    private Map<Long, Relationship> relationshipsById(Map<Long, Named> scope, Set<String> states) {
        Map<Long, Relationship> found = new LinkedHashMap<>();
        if (scope.isEmpty()) {
            return found;
        }
        jdbc.sql("""
                        select id, source_table_id, source_columns, target_table_id, target_columns, cardinality,
                               state, note from bi_relationship
                        where source_table_id in (:ids) and target_table_id in (:ids) and state in (:states)
                        order by id""")
                .param("ids", scope.keySet()).param("states", states)
                .query(rs -> {
                    Named from = scope.get(rs.getLong("source_table_id"));
                    Named to = scope.get(rs.getLong("target_table_id"));
                    found.put(rs.getLong("id"), new Relationship(
                            new End(from.schema(), from.table(), strings(rs.getArray("source_columns"))),
                            new End(to.schema(), to.table(), strings(rs.getArray("target_columns"))),
                            com.easybi.graph.relationship.RelationshipModel.Cardinality.valueOf(rs.getString("cardinality")),
                            rs.getString("state"), rs.getString("note")));
                });
        return found;
    }

    private List<Relationship> relationships(Map<Long, Named> scope) {
        return List.copyOf(relationshipsById(scope, Set.of("VERIFIED", "REJECTED")).values());
    }

    private List<JoinPreference> preferences(Map<Long, Named> scope) {
        if (scope.isEmpty()) {
            return List.of();
        }
        Map<Long, Relationship> verified = relationshipsById(scope, Set.of("VERIFIED"));
        List<JoinPreference> list = new ArrayList<>();
        jdbc.sql("""
                        select relationship_ids, note from knowledge_join_preference
                        where table_a in (:ids) and table_b in (:ids) order by id""")
                .param("ids", scope.keySet())
                .query(rs -> {
                    List<PathJoin> path = new ArrayList<>();
                    for (Object o : (Object[]) rs.getArray("relationship_ids").getArray()) {
                        Relationship r = verified.get(((Number) o).longValue());
                        if (r == null) {
                            return; // a join of the path is no longer verified: the preference is ignored anyway
                        }
                        path.add(new PathJoin(r.from(), r.to()));
                    }
                    list.add(new JoinPreference(path, rs.getString("note")));
                });
        return list;
    }

    private List<TermMeaning> ontology(Map<Long, Named> scope) {
        if (scope.isEmpty()) {
            return List.of();
        }
        // Terms whose rule is on a table of the scope, or that are mapped to one (or to one of its columns).
        List<Long> terms = jdbc.sql("""
                        select g.id from glossary_term g
                        where g.status <> 'DEPRECATED' and (
                              exists (select 1 from glossary_term_rule r where r.term_id = g.id and r.table_id in (:ids))
                           or exists (select 1 from glossary_term_mapping m
                                      left join bi_table tb on m.target_type = 'TABLE' and tb.canonical_id = m.canonical_id
                                      left join bi_column co on m.target_type = 'COLUMN' and co.canonical_id = m.canonical_id
                                      where m.term_id = g.id and coalesce(tb.id, co.table_id) in (:ids)))
                        order by g.key""")
                .param("ids", scope.keySet()).query(Long.class).list();
        if (terms.isEmpty()) {
            return List.of();
        }
        Map<Long, List<TermRelation>> relations = new HashMap<>();
        jdbc.sql("""
                        select r.from_term_id, r.relation, t.key from glossary_term_relation r
                        join glossary_term t on t.id = r.to_term_id where r.from_term_id in (:terms)
                        order by r.from_term_id, r.relation, t.key""")
                .param("terms", terms)
                .query(rs -> {
                    relations.computeIfAbsent(rs.getLong("from_term_id"), k -> new ArrayList<>())
                            .add(new TermRelation(rs.getString("relation"), rs.getString("key")));
                });
        List<TermMeaning> list = new ArrayList<>();
        jdbc.sql("""
                        select g.id, g.key, r.kind, r.table_id, r.expression, r.filter, r.unit from glossary_term g
                        left join glossary_term_rule r on r.term_id = g.id where g.id in (:terms) order by g.key""")
                .param("terms", terms)
                .query(rs -> {
                    long id = rs.getLong("id");
                    List<TermRelation> rel = relations.getOrDefault(id, List.of());
                    if (rs.getString("kind") == null && rel.isEmpty()) {
                        return;
                    }
                    Long tableId = (Long) rs.getObject("table_id");
                    Named t = tableId == null ? null : scope.get(tableId);
                    TableRef table = t == null ? null : new TableRef(t.schema(), t.table());
                    if (tableId != null && table == null) {
                        return; // a rule on a table of another connection: not this pack's to carry
                    }
                    list.add(new TermMeaning(rs.getString("key"), rs.getString("kind"), table,
                            rs.getString("expression"), rs.getString("filter"), rs.getString("unit"), rel));
                });
        return list;
    }

    private List<Example> examples(Map<Long, Named> scope) {
        if (scope.isEmpty()) {
            return List.of();
        }
        List<Example> list = new ArrayList<>();
        jdbc.sql("""
                        select e.question, e.answer::text as answer, e.note, e.status, e.table_ids, w.key as workspace,
                               d.key as dataset
                        from ask_example e join workspace w on w.id = e.workspace_id
                        left join bi_dataset d on d.id = e.dataset_id
                        where e.table_ids <@ cast(:ids as bigint[]) order by e.id""")
                .param("ids", scope.keySet().toArray(Long[]::new))
                .query(rs -> {
                    ExampleAnswer a = json.readValue(rs.getString("answer"), ExampleAnswer.class);
                    if (a.datasetId() != null && rs.getString("dataset") == null) {
                        return; // its dataset was deleted
                    }
                    ProposedDataset proposed = a.proposedDataset() == null ? null : proposed(a.proposedDataset(), scope);
                    if (a.datasetId() == null && proposed == null) {
                        return;
                    }
                    list.add(new Example(rs.getString("workspace"), rs.getString("question"),
                            rs.getString("dataset"), proposed, a.query() == null ? null : a.query().withDatasetId(null),
                            a.title(), rs.getString("note"), rs.getString("status")));
                });
        return list;
    }

    private static ProposedDataset proposed(DatasetRequest p, Map<Long, Named> scope) {
        List<ProposedTable> tables = new ArrayList<>();
        for (TableRequest t : p.tables()) {
            Named n = t.tableId() == null ? null : scope.get(t.tableId());
            if (n == null) {
                return null;
            }
            tables.add(new ProposedTable(t.alias(), n.schema(), n.table(), t.parentAlias(), t.joinType(),
                    t.cardinality(), t.joinColumns(), t.rangeConditions()));
        }
        return new ProposedDataset(p.name(), tables, p.fields(), p.calculatedFields());
    }

    static List<String> strings(Array array) throws SQLException {
        return array == null ? List.of() : Arrays.asList((String[]) array.getArray());
    }
}
