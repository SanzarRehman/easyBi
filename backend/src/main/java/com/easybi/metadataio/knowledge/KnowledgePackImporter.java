package com.easybi.metadataio.knowledge;

import com.easybi.ai.describe.DescriptionService;
import com.easybi.ai.learn.AskExampleService;
import com.easybi.ai.learn.LearnApi.ExampleAnswer;
import com.easybi.ai.learn.LearnApi.ExampleSource;
import com.easybi.ai.learn.LearnApi.ExampleStatus;
import com.easybi.ai.learn.LearnApi.ExampleUpdate;
import com.easybi.common.ApiException;
import com.easybi.dataset.DatasetApi.DatasetRequest;
import com.easybi.dataset.DatasetApi.TableRequest;
import com.easybi.glossary.OntologyService;
import com.easybi.glossary.OntologyService.Kind;
import com.easybi.glossary.OntologyService.Relation;
import com.easybi.glossary.OntologyService.RelationRequest;
import com.easybi.glossary.OntologyService.Rule;
import com.easybi.glossary.OntologyService.RuleRequest;
import com.easybi.graph.relationship.RelationshipModel;
import com.easybi.graph.relationship.RelationshipModel.State;
import com.easybi.graph.relationship.RelationshipRepository;
import com.easybi.graph.relationship.RelationshipService;
import com.easybi.graph.relationship.RelationshipService.CreateRequest;
import com.easybi.graph.relationship.RelationshipService.ReviewRequest;
import com.easybi.identity.AppUser;
import com.easybi.knowledge.JoinPreferenceService;
import com.easybi.knowledge.KnowledgeApi.AiUseRequest;
import com.easybi.knowledge.KnowledgeApi.PreferPath;
import com.easybi.knowledge.KnowledgeModel.AiUse;
import com.easybi.knowledge.KnowledgeService;
import com.easybi.metadataio.CatalogRefs;
import com.easybi.metadataio.CatalogRefs.TableRef;
import com.easybi.metadataio.ContentKeys;
import com.easybi.metadataio.ImportRun;
import com.easybi.metadataio.ImportRun.Outcome;
import com.easybi.metadataio.knowledge.KnowledgePack.Column;
import com.easybi.metadataio.knowledge.KnowledgePack.End;
import com.easybi.metadataio.knowledge.KnowledgePack.Example;
import com.easybi.metadataio.knowledge.KnowledgePack.JoinPreference;
import com.easybi.metadataio.knowledge.KnowledgePack.Pack;
import com.easybi.metadataio.knowledge.KnowledgePack.PathJoin;
import com.easybi.metadataio.knowledge.KnowledgePack.ProposedTable;
import com.easybi.metadataio.knowledge.KnowledgePack.Relationship;
import com.easybi.metadataio.knowledge.KnowledgePack.Schema;
import com.easybi.metadataio.knowledge.KnowledgePack.Table;
import com.easybi.metadataio.knowledge.KnowledgePack.TermMeaning;
import com.easybi.metadataio.knowledge.KnowledgePack.TermRelation;
import com.easybi.metadataio.knowledge.KnowledgePack.ValueMeaning;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * Applies a knowledge pack, row by row through {@link ImportRun} (so a dry run shows exactly what would change):
 * schema settings, reviewed table and column knowledge, joins (approved, rejected or created as verified), preferred
 * join paths, glossary meanings and verified examples. Every row compares with what exists and writes only what
 * differs; whatever it writes is reviewed by the importer. The catalog is never created: a table or column the
 * target does not have is an error row. Examples are checked as the importer, with their security.
 */
@Service
public class KnowledgePackImporter {

    static final String SCHEMAS = "schemas";
    static final String TABLES = "tables";
    static final String COLUMNS = "columns";
    static final String RELATIONSHIPS = "relationships";
    static final String PREFERENCES = "joinPreferences";
    static final String ONTOLOGY = "ontology";
    static final String RELATIONS = "relations";
    static final String EXAMPLES = "examples";

    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final CatalogRefs refs;
    private final ContentKeys keys;
    private final KnowledgeService knowledge;
    private final RelationshipService relationships;
    private final RelationshipRepository relationshipRepository;
    private final JoinPreferenceService preferences;
    private final OntologyService ontology;
    private final AskExampleService examples;

    public KnowledgePackImporter(JdbcClient jdbc, JsonMapper json, CatalogRefs refs, ContentKeys keys,
                                 KnowledgeService knowledge, RelationshipService relationships,
                                 RelationshipRepository relationshipRepository, JoinPreferenceService preferences,
                                 OntologyService ontology, AskExampleService examples) {
        this.jdbc = jdbc;
        this.json = json;
        this.refs = refs;
        this.keys = keys;
        this.knowledge = knowledge;
        this.relationships = relationships;
        this.relationshipRepository = relationshipRepository;
        this.preferences = preferences;
        this.ontology = ontology;
        this.examples = examples;
    }

    public Pack read(byte[] bytes) {
        Pack pack;
        try {
            pack = json.rebuild().disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build()
                    .readValue(bytes, Pack.class);
        } catch (JacksonException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "The file is not a knowledge pack: "
                    + e.getOriginalMessage());
        }
        if (pack == null || !KnowledgePack.FORMAT.equals(pack.format())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "The file is not a knowledge pack (format must be "
                    + KnowledgePack.FORMAT + ")");
        }
        if (pack.version() == null || pack.version() > KnowledgePack.VERSION) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Knowledge pack version " + pack.version()
                    + " is not supported (at most " + KnowledgePack.VERSION + ")");
        }
        return pack;
    }

    /** Objects in the pack: rows of the import. */
    public static int size(Pack pack) {
        int n = count(pack.schemas()) + count(pack.relationships()) + count(pack.joinPreferences())
                + count(pack.examples());
        for (Table t : list(pack.tables())) {
            n += 1 + count(t.columns());
        }
        for (TermMeaning m : list(pack.ontology())) {
            n += 1 + count(m.relations());
        }
        return n;
    }

    /**
     * {@code connection}: the target connection's key, when it differs from the pack's. {@code dryRun}: examples are
     * not embedded (no model call for a plan).
     */
    public void run(ImportRun run, AppUser user, Pack pack, String connection, boolean dryRun) {
        String target = connection == null || connection.isBlank() ? pack.connection() : connection.trim();
        if (target == null || target.isBlank() || refs.connection(target).isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "No connection with the key '" + target
                    + "' here; import into an existing connection (connection=<key>)");
        }
        int i = 0;
        for (Schema s : list(pack.schemas())) {
            i++;
            run.step(SCHEMAS, i, "SCHEMA", target + "/" + s.schema(), () -> schema(user, target, s));
        }
        i = 0;
        int c = 0;
        for (Table t : list(pack.tables())) {
            i++;
            String ref = target + "/" + t.schema() + "." + t.table();
            run.step(TABLES, i, "TABLE", ref, () -> table(user, target, t));
            for (Column col : list(t.columns())) {
                c++;
                run.step(COLUMNS, c, "COLUMN", ref + "." + col.column(), () -> column(user, target, t, col));
            }
        }
        i = 0;
        for (Relationship r : list(pack.relationships())) {
            i++;
            run.step(RELATIONSHIPS, i, "RELATIONSHIP", label(target, r.from(), r.to()),
                    () -> relationship(user, target, r));
        }
        i = 0;
        for (JoinPreference p : list(pack.joinPreferences())) {
            i++;
            run.step(PREFERENCES, i, "JOIN_PREFERENCE", preferenceLabel(target, p), () -> preference(user, target, p));
        }
        i = 0;
        int r = 0;
        for (TermMeaning m : list(pack.ontology())) {
            i++;
            run.step(ONTOLOGY, i, "GLOSSARY_TERM", m.term(), () -> meaning(user, target, m));
            for (TermRelation rel : list(m.relations())) {
                r++;
                run.step(RELATIONS, r, "TERM_RELATION", m.term() + " " + rel.relation() + " " + rel.term(),
                        () -> relation(user, m.term(), rel));
            }
        }
        i = 0;
        for (Example e : list(pack.examples())) {
            i++;
            run.step(EXAMPLES, i, "ASK_EXAMPLE", e.workspace() + ": " + e.question(), () -> example(user, target, e, !dryRun));
        }
    }

    // ---- schemas, tables, columns ------------------------------------------------------------------------------

    private Outcome schema(AppUser user, String connection, Schema s) {
        Long schemaId = jdbc.sql("select id from bi_schema where source_id = ? and name = ? and status = 'ACTIVE'")
                .params(connection, s.schema()).query(Long.class).optional()
                .orElseThrow(() -> new ApiException(HttpStatus.BAD_REQUEST, "Schema " + connection + "/" + s.schema()
                        + " is not in the catalog"));
        AiUse wanted = parse(AiUse.class, s.aiUse(), "aiUse");
        if (wanted == null || knowledge.aiUse(schemaId) == wanted) {
            return Outcome.unchanged();
        }
        knowledge.setAiUse(user, schemaId, new AiUseRequest(wanted));
        return Outcome.updated(List.of("aiUse"));
    }

    private Outcome table(AppUser user, String connection, Table t) {
        TableRef ref = refs.requireTable(connection, t.schema(), t.table());
        if (t.description() == null && t.kind() == null && t.grain() == null) {
            return Outcome.unchanged().withReason("Only its columns carry reviewed knowledge");
        }
        String description = t.description() == null ? null
                : DescriptionService.cap(DescriptionService.clean(t.description()), 1000);
        String kind = t.kind() == null || t.kind().isBlank() ? null : t.kind().trim().toUpperCase();
        String grain = t.grain() == null || t.grain().isBlank() ? null : cap(t.grain().trim(), 300);
        Map<String, Object> current = jdbc.sql("""
                        select ai_status, ai_description, ai_kind, ai_grain from bi_table where id = ?""")
                .param(ref.id()).query().singleRow();
        List<String> changes = new ArrayList<>();
        if (!"APPROVED".equals(current.get("ai_status"))) {
            changes.add("reviewed");
        }
        compare(changes, "description", current.get("ai_description"), description);
        compare(changes, "kind", current.get("ai_kind"), kind);
        compare(changes, "grain", current.get("ai_grain"), grain);
        if (changes.isEmpty()) {
            return Outcome.unchanged();
        }
        jdbc.sql("""
                        update bi_table set ai_description = ?, ai_kind = ?, ai_grain = ?, ai_status = 'APPROVED',
                               ai_reviewed_by = ?, ai_reviewed_at = now() where id = ?""")
                .params(description, kind, grain, user.username(), ref.id()).update();
        return Outcome.updated(changes);
    }

    private Outcome column(AppUser user, String connection, Table t, Column col) {
        TableRef ref = refs.requireTable(connection, t.schema(), t.table());
        long columnId = refs.requireColumn(ref, col.column());
        String description = col.description() == null ? null
                : DescriptionService.cap(DescriptionService.clean(col.description()), 500);
        String role = col.role() == null || col.role().isBlank() ? null : col.role().trim().toUpperCase();
        String unit = col.unit() == null || col.unit().isBlank() ? null : cap(col.unit().trim(), 40);
        List<ValueMeaning> values = col.values() == null || col.values().isEmpty() ? null : col.values();
        Map<String, Object> current = jdbc.sql("""
                        select ai_status, ai_description, ai_role, ai_unit, ai_values::text as vals
                        from bi_column where id = ?""")
                .param(columnId).query().singleRow();
        List<String> changes = new ArrayList<>();
        if (!"APPROVED".equals(current.get("ai_status"))) {
            changes.add("reviewed");
        }
        compare(changes, "description", current.get("ai_description"), description);
        compare(changes, "role", current.get("ai_role"), role);
        compare(changes, "unit", current.get("ai_unit"), unit);
        List<ValueMeaning> currentValues = current.get("vals") == null ? null
                : json.readValue((String) current.get("vals"), new TypeReference<List<ValueMeaning>>() { });
        if (!Objects.equals(currentValues == null || currentValues.isEmpty() ? null : currentValues, values)) {
            changes.add("values");
        }
        if (changes.isEmpty()) {
            return Outcome.unchanged();
        }
        jdbc.sql("""
                        update bi_column set ai_description = ?, ai_role = ?, ai_unit = ?, ai_values = cast(? as jsonb),
                               ai_status = 'APPROVED', ai_reviewed_by = ?, ai_reviewed_at = now() where id = ?""")
                .params(description, role, unit, values == null ? null : json.writeValueAsString(values),
                        user.username(), columnId).update();
        return Outcome.updated(changes);
    }

    // ---- joins -------------------------------------------------------------------------------------------------

    private Optional<RelationshipModel.Relationship> existing(String connection, End from, End to) {
        TableRef a = refs.requireTable(connection, from.schema(), from.table());
        TableRef b = refs.requireTable(connection, to.schema(), to.table());
        return relationshipRepository.findBySignature(RelationshipModel.signature(a.canonicalId(), list(from.columns()),
                b.canonicalId(), list(to.columns())));
    }

    private Outcome relationship(AppUser user, String connection, Relationship r) {
        State wanted = parse(State.class, r.state(), "state");
        if (wanted != State.VERIFIED && wanted != State.REJECTED) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "A pack's join is VERIFIED or REJECTED");
        }
        Optional<RelationshipModel.Relationship> known = existing(connection, r.from(), r.to());
        if (known.isPresent()) {
            if (known.get().state() == wanted) {
                return Outcome.unchanged();
            }
            if (wanted == State.VERIFIED) {
                relationships.approve(user, known.get().id(), new ReviewRequest(r.note()));
            } else {
                relationships.reject(user, known.get().id(), new ReviewRequest(r.note()));
            }
            return Outcome.updated(List.of("state: " + known.get().state() + " → " + wanted));
        }
        if (wanted == State.REJECTED) {
            return Outcome.unchanged().withReason("Not suggested here, so there is nothing to reject");
        }
        TableRef a = refs.requireTable(connection, r.from().schema(), r.from().table());
        TableRef b = refs.requireTable(connection, r.to().schema(), r.to().table());
        relationships.create(user, new CreateRequest(a.id(), list(r.from().columns()), b.id(), list(r.to().columns()),
                r.cardinality(), r.note()));
        return Outcome.created();
    }

    private Outcome preference(AppUser user, String connection, JoinPreference p) {
        if (p.path() == null || p.path().isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "A preferred path needs its joins");
        }
        List<Long> ids = new ArrayList<>();
        for (PathJoin j : p.path()) {
            RelationshipModel.Relationship r = existing(connection, j.from(), j.to())
                    .filter(x -> x.state() == State.VERIFIED)
                    .orElseThrow(() -> new ApiException(HttpStatus.BAD_REQUEST, "The join "
                            + label(connection, j.from(), j.to()) + " is not verified here"));
            ids.add(r.id());
        }
        List<Long> sorted = ids.stream().distinct().sorted().toList();
        boolean same = jdbc.sql("""
                        select count(*) from knowledge_join_preference
                        where relationship_ids = cast(:ids as bigint[]) and coalesce(note, '') = coalesce(:note, '')""")
                .param("ids", sorted.toArray(Long[]::new)).param("note", p.note() == null ? null : p.note().strip())
                .query(Long.class).single() > 0;
        if (same) {
            return Outcome.unchanged();
        }
        preferences.prefer(user, new PreferPath(sorted, p.note()));
        return Outcome.created();
    }

    // ---- glossary meanings -------------------------------------------------------------------------------------

    private long term(String key) {
        return keys.id(ContentKeys.Kind.TERM, key).orElseThrow(() -> new ApiException(HttpStatus.BAD_REQUEST,
                "No glossary term with the key '" + key + "'; import the glossary (or a bundle) first"));
    }

    private Outcome meaning(AppUser user, String connection, TermMeaning m) {
        long termId = term(m.term());
        Kind kind = parse(Kind.class, m.kind(), "kind");
        if (kind == null) {
            return Outcome.unchanged().withReason("Only its relations");
        }
        Long tableId = m.table() == null ? null : refs.requireTable(connection, m.table().schema(), m.table().table()).id();
        Optional<Rule> current = ontology.rule(termId);
        if (current.isPresent() && current.get().kind() == kind && Objects.equals(current.get().tableId(), tableId)
                && Objects.equals(blank(current.get().expression()), blank(m.expression()))
                && Objects.equals(blank(current.get().filter()), blank(m.filter()))
                && Objects.equals(blank(current.get().unit()), blank(m.unit()))) {
            return Outcome.unchanged();
        }
        ontology.saveRule(user, termId, new RuleRequest(kind, tableId, m.expression(), m.filter(), m.unit()));
        return current.isPresent() ? Outcome.updated(List.of("rule")) : Outcome.created();
    }

    private Outcome relation(AppUser user, String fromKey, TermRelation rel) {
        long from = term(fromKey);
        long to = term(rel.term());
        Relation relation = parse(Relation.class, rel.relation(), "relation");
        if (relation == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Name the relation");
        }
        boolean exists = ontology.relations(from).stream().anyMatch(r -> "OUT".equals(r.direction())
                && r.termId() == to && r.relation() == relation);
        if (exists) {
            return Outcome.unchanged();
        }
        ontology.relate(user, from, new RelationRequest(to, relation));
        return Outcome.created();
    }

    // ---- examples ----------------------------------------------------------------------------------------------

    private Outcome example(AppUser user, String connection, Example e, boolean embed) {
        long workspaceId = keys.id(ContentKeys.Kind.WORKSPACE, e.workspace()).orElseThrow(() -> new ApiException(
                HttpStatus.BAD_REQUEST, "No workspace with the key '" + e.workspace() + "'"));
        ExampleAnswer answer;
        if (e.dataset() != null) {
            long datasetId = keys.id(ContentKeys.Kind.DATASET, e.dataset()).orElseThrow(() -> new ApiException(
                    HttpStatus.BAD_REQUEST, "No dataset with the key '" + e.dataset() + "'"));
            answer = new ExampleAnswer(datasetId, null, null, e.query(), e.title(), null);
        } else if (e.proposedDataset() != null) {
            List<TableRequest> tables = new ArrayList<>();
            for (ProposedTable t : list(e.proposedDataset().tables())) {
                TableRef ref = refs.requireTable(connection, t.schema(), t.table());
                tables.add(new TableRequest(t.alias(), ref.id(), t.parentAlias(), t.joinType(), t.cardinality(),
                        t.joinColumns(), t.rangeConditions()));
            }
            answer = new ExampleAnswer(null, null, new DatasetRequest(workspaceId, e.proposedDataset().name(), null,
                    tables, e.proposedDataset().fields(), e.proposedDataset().calculatedFields()), e.query(), e.title(),
                    null);
        } else {
            throw new ApiException(HttpStatus.BAD_REQUEST, "An example needs a dataset or a proposed dataset");
        }
        ExampleStatus status = parse(ExampleStatus.class, e.status(), "status");
        Optional<Long> same = jdbc.sql("""
                        select id from ask_example where workspace_id = ? and lower(question) = lower(?)
                        order by id limit 1""")
                .params(workspaceId, e.question() == null ? "" : e.question().trim()).query(Long.class).optional();
        if (same.isEmpty()) {
            long id = examples.create(user, workspaceId, e.question(), answer, e.note(), ExampleSource.MANUAL,
                    embed);
            if (status == ExampleStatus.RETIRED) {
                examples.update(user, id, new ExampleUpdate(null, null, null, ExampleStatus.RETIRED));
            }
            return Outcome.created();
        }
        var current = examples.get(same.get());
        List<String> changes = new ArrayList<>();
        boolean queryChanged = !Objects.equals(json.valueToTree(current.answer().query().withDatasetId(null)),
                json.valueToTree(e.query() == null ? null : e.query().withDatasetId(null)));
        if (queryChanged) {
            changes.add("query");
        }
        if (!Objects.equals(blank(current.note()), blank(e.note()))) {
            changes.add("note");
        }
        if (status != null && status != current.status()) {
            changes.add("status");
        }
        if (changes.isEmpty()) {
            return Outcome.unchanged();
        }
        examples.update(user, current.id(), new ExampleUpdate(null, queryChanged ? e.query() : null,
                changes.contains("note") ? Objects.requireNonNullElse(e.note(), "") : null,
                changes.contains("status") ? status : null));
        return Outcome.updated(changes);
    }

    // ---- helpers -----------------------------------------------------------------------------------------------

    private static <E extends Enum<E>> E parse(Class<E> type, String value, String field) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Enum.valueOf(type, value.trim().toUpperCase());
        } catch (IllegalArgumentException ex) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Unknown " + field + " '" + value + "'");
        }
    }

    private static void compare(List<String> changes, String name, Object current, String wanted) {
        if (!Objects.equals(blank(current == null ? null : current.toString()), blank(wanted))) {
            changes.add(name);
        }
    }

    private static String blank(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static String cap(String value, int max) {
        return value.length() <= max ? value : value.substring(0, max);
    }

    private static String label(String connection, End from, End to) {
        return connection + "/" + from.schema() + "." + from.table() + "(" + String.join(",", list(from.columns()))
                + ") → " + to.schema() + "." + to.table() + "(" + String.join(",", list(to.columns())) + ")";
    }

    private static String preferenceLabel(String connection, JoinPreference p) {
        if (p.path() == null || p.path().isEmpty()) {
            return connection;
        }
        End first = p.path().getFirst().from();
        End last = p.path().getLast().to();
        return connection + "/" + first.schema() + "." + first.table() + " … " + last.schema() + "." + last.table();
    }

    private static <T> List<T> list(List<T> values) {
        return values == null ? List.of() : values;
    }

    private static int count(List<?> values) {
        return values == null ? 0 : values.size();
    }
}
