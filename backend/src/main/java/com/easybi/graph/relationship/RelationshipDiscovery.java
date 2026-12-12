package com.easybi.graph.relationship;

import com.easybi.graph.GraphProperties;
import com.easybi.graph.GraphScope;
import com.easybi.graph.relationship.NameInference.Candidate;
import com.easybi.graph.relationship.NameInference.Column;
import com.easybi.graph.relationship.NameInference.Table;
import com.easybi.graph.relationship.RelationshipModel.Cardinality;
import com.easybi.graph.relationship.RelationshipModel.Method;
import com.easybi.graph.relationship.RelationshipModel.Relationship;
import com.easybi.graph.relationship.RelationshipModel.State;
import com.easybi.graph.relationship.RelationshipRepository.Draft;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Fills the relationship registry from the catalog after every scan, idempotently (KG-02..04, KG-12).
 *
 * <ul>
 *   <li>Declared foreign keys of in-scope tables become DATABASE_CONSTRAINT / VERIFIED. A candidate that a key now
 *   declares is upgraded; a human rejection is kept.</li>
 *   <li>Name-inference candidates between in-scope tables are PENDING_REVIEW. A join already in the registry in any
 *   state (declared, rejected, human-defined) is never proposed again.</li>
 *   <li>Keys that disappeared and candidates whose evidence is gone are removed; rejected rows always stay, so a
 *   rejected candidate stays rejected on later scans.</li>
 * </ul>
 */
@Service
public class RelationshipDiscovery {

    private static final Logger log = LoggerFactory.getLogger(RelationshipDiscovery.class);
    static final String ACTOR = "system";

    private final JdbcClient jdbc;
    private final RelationshipRepository repository;
    private final GraphScope scope;
    private final GraphProperties properties;
    private final JsonMapper json;

    public RelationshipDiscovery(JdbcClient jdbc, RelationshipRepository repository, GraphScope scope,
                                 GraphProperties properties, JsonMapper json) {
        this.jdbc = jdbc;
        this.repository = repository;
        this.scope = scope;
        this.properties = properties;
        this.json = json;
    }

    /** {@code inferenceSkipped}: more in-scope tables than easybi.graph.inference.max-tables. */
    public record Result(int keysAdded, int keysUpgraded, int candidatesAdded, int candidatesUpdated, int removed,
                         boolean inferenceSkipped) {
        public boolean changed() {
            return keysAdded + keysUpgraded + candidatesAdded + removed > 0;
        }
    }

    private record ScopeTable(long id, String canonicalId, String schema, String name, String objectType) {
    }

    private record ForeignKey(long tableId, String name, List<String> columns, String refCanonicalId,
                              List<String> refColumns, String definition) {
    }

    @Transactional
    public Result discover(String connectionKey, Long scanJobId) {
        List<Long> schemaIds = scope.schemaIds(connectionKey);
        if (schemaIds.isEmpty()) {
            return new Result(0, 0, 0, 0, 0, false);
        }
        Map<Long, ScopeTable> tables = new HashMap<>();
        jdbc.sql("""
                        select t.id, t.canonical_id, s.name as schema_name, t.name, t.object_type
                        from bi_table t join bi_schema s on s.id = t.schema_id
                        where t.schema_id in (:ids) and t.status = 'ACTIVE'""")
                .param("ids", schemaIds)
                .query(rs -> {
                    tables.put(rs.getLong("id"), new ScopeTable(rs.getLong("id"), rs.getString("canonical_id"),
                            rs.getString("schema_name"), rs.getString("name"), rs.getString("object_type")));
                });
        Map<String, Relationship> existing = new HashMap<>();
        for (Relationship r : repository.ofConnection(connectionKey)) {
            existing.put(RelationshipModel.signature(r.source().canonicalId(), r.source().columns(),
                    r.target().canonicalId(), r.target().columns()), r);
        }
        Facts facts = facts(tables.keySet());
        Set<Long> seen = new HashSet<>();
        int[] keys = registerKeys(connectionKey, scanJobId, tables, facts, existing, seen);

        boolean skipped = tables.size() > properties.inference().maxTables();
        int[] candidates = {0, 0};
        if (skipped) {
            log.warn("Join inference skipped for '{}': {} tables in scope (easybi.graph.inference.max-tables = {})",
                    connectionKey, tables.size(), properties.inference().maxTables());
        } else {
            candidates = registerCandidates(connectionKey, scanJobId, tables, facts, existing, seen);
        }

        List<Long> stale = new ArrayList<>();
        for (Relationship r : existing.values()) {
            boolean inScope = tables.containsKey(r.source().tableId());
            boolean staleKey = r.method() == Method.DATABASE_CONSTRAINT && r.state() != State.REJECTED;
            boolean staleCandidate = !skipped && r.method() == Method.NAME_INFERENCE
                    && r.state() == State.PENDING_REVIEW;
            if (inScope && !seen.contains(r.id()) && (staleKey || staleCandidate)) {
                stale.add(r.id());
            }
        }
        int removed = repository.deleteIds(stale);
        Result result = new Result(keys[0], keys[1], candidates[0], candidates[1], removed, skipped);
        log.info("Relationships of '{}': +{} keys, {} upgraded, +{} candidates, {} removed", connectionKey,
                result.keysAdded(), result.keysUpgraded(), result.candidatesAdded(), result.removed());
        return result;
    }

    private int[] registerKeys(String connectionKey, Long scanJobId, Map<Long, ScopeTable> tables, Facts facts,
                               Map<String, Relationship> existing, Set<Long> seen) {
        int added = 0;
        int upgraded = 0;
        Map<String, Long> targetIds = targetIds(facts.foreignKeys());
        for (ForeignKey fk : facts.foreignKeys()) {
            Long targetId = targetIds.get(fk.refCanonicalId());
            ScopeTable source = tables.get(fk.tableId());
            if (targetId == null || fk.columns().size() != fk.refColumns().size() || fk.columns().isEmpty()) {
                continue;
            }
            Cardinality cardinality = facts.unique(fk.tableId(), fk.columns()) ? Cardinality.ONE_TO_ONE
                    : Cardinality.MANY_TO_ONE;
            ObjectNode evidence = json.createObjectNode().put("constraint", fk.name())
                    .put("definition", fk.definition());
            String signature = RelationshipModel.signature(source.canonicalId(), fk.columns(), fk.refCanonicalId(),
                    fk.refColumns());
            Relationship current = existing.get(signature);
            if (current == null) {
                long id = repository.insert(new Draft(connectionKey, source.id(), source.canonicalId(), fk.columns(),
                        source.name(), targetId, fk.refCanonicalId(), fk.refColumns(), cardinality,
                        Method.DATABASE_CONSTRAINT, 1.0, State.VERIFIED, evidence, fk.name(), null), ACTOR,
                        scanJobId);
                seen.add(id);
                added++;
                continue;
            }
            seen.add(current.id());
            if (current.state() == State.REJECTED || current.method() == Method.HUMAN_DEFINED) {
                repository.touch(current.id(), scanJobId);
            } else if (current.method() != Method.DATABASE_CONSTRAINT) {
                evidence.set("previously", json.valueToTree(java.util.Map.of("method", current.method().name(),
                        "state", current.state().name())));
                repository.updateDiscovered(current.id(), Method.DATABASE_CONSTRAINT, State.VERIFIED, 1.0,
                        current.cardinality(), evidence, fk.name(), scanJobId);
                upgraded++;
            } else {
                repository.updateDiscovered(current.id(), Method.DATABASE_CONSTRAINT, current.state(), 1.0,
                        current.cardinality(), evidence, fk.name(), scanJobId);
            }
        }
        return new int[] {added, upgraded};
    }

    private int[] registerCandidates(String connectionKey, Long scanJobId, Map<Long, ScopeTable> tables,
                                     Facts facts, Map<String, Relationship> existing, Set<Long> seen) {
        List<Table> inputs = new ArrayList<>();
        for (ScopeTable t : tables.values()) {
            inputs.add(new Table(t.id(), t.canonicalId(), t.schema(), t.name(),
                    t.objectType().contains("VIEW"), facts.columns().getOrDefault(t.id(), List.of()),
                    facts.primaryKeys().getOrDefault(t.id(), List.of()),
                    facts.uniqueColumns().getOrDefault(t.id(), Set.of()),
                    facts.foreignKeyColumns().getOrDefault(t.id(), Set.of())));
        }
        int added = 0;
        int updated = 0;
        for (Candidate c : NameInference.infer(inputs, properties.inference().maxCandidates(),
                properties.inference().minConfidence())) {
            List<String> sourceColumns = List.of(c.sourceColumn().name());
            List<String> targetColumns = List.of(c.targetColumn().name());
            String signature = RelationshipModel.signature(c.source().canonicalId(), sourceColumns,
                    c.target().canonicalId(), targetColumns);
            ObjectNode evidence = json.createObjectNode().put("rule", c.rule())
                    .put("sourceColumn", c.sourceColumn().name()).put("sourceType", c.sourceColumn().dataType())
                    .put("targetColumn", c.targetColumn().name()).put("targetType", c.targetColumn().dataType())
                    .put("matchedName", c.matchedName())
                    .put("typesIdentical", c.sourceColumn().dataType().equalsIgnoreCase(c.targetColumn().dataType()))
                    .put("competingTargets", c.competingTargets());
            Relationship current = existing.get(signature);
            if (current == null) {
                long id = repository.insert(new Draft(connectionKey, c.source().id(), c.source().canonicalId(),
                        sourceColumns, c.source().name(), c.target().id(), c.target().canonicalId(), targetColumns,
                        c.cardinality(), Method.NAME_INFERENCE, c.confidence(), State.PENDING_REVIEW, evidence, null,
                        null), ACTOR, scanJobId);
                existing.put(signature, repository.find(id).orElseThrow());
                seen.add(id);
                added++;
            } else {
                seen.add(current.id());
                if (current.method() == Method.NAME_INFERENCE && current.state() == State.PENDING_REVIEW) {
                    // A data check of the join (knowledge preparation) stays, and keeps moving the confidence.
                    double confidence = c.confidence();
                    tools.jackson.databind.JsonNode overlap = current.evidence() == null ? null
                            : current.evidence().get("valueOverlap");
                    if (overlap != null && overlap.isObject()) {
                        evidence.set("valueOverlap", overlap);
                        confidence = valueAdjusted(confidence, overlap.path("checked").asInt(0),
                                overlap.path("ratio").asDouble(0));
                    }
                    repository.updateDiscovered(current.id(), Method.NAME_INFERENCE, State.PENDING_REVIEW,
                            confidence, current.cardinality(), evidence, null, scanJobId);
                    updated++;
                } else {
                    repository.touch(current.id(), scanJobId);
                }
            }
        }
        return new int[] {added, updated};
    }

    /**
     * A name-inferred confidence moved by the share of values found on the other side (at least 5 values read):
     * nearly all raise it, fewer than half lower it. Same rule as the knowledge join check.
     */
    public static double valueAdjusted(double confidence, int checked, double ratio) {
        if (checked < 5) {
            return confidence;
        }
        if (ratio >= 0.98) {
            return Math.max(confidence, 0.95);
        }
        if (ratio >= 0.9) {
            return Math.max(confidence, 0.85);
        }
        return ratio < 0.5 ? Math.min(confidence, 0.2) : confidence;
    }

    private Map<String, Long> targetIds(List<ForeignKey> keys) {
        Map<String, Long> ids = new HashMap<>();
        List<String> canonical = keys.stream().map(ForeignKey::refCanonicalId).distinct().toList();
        for (int i = 0; i < canonical.size(); i += 1000) {
            jdbc.sql("select id, canonical_id from bi_table where canonical_id in (:ids) and status = 'ACTIVE'")
                    .param("ids", canonical.subList(i, Math.min(canonical.size(), i + 1000)))
                    .query(rs -> {
                        ids.put(rs.getString("canonical_id"), rs.getLong("id"));
                    });
        }
        return ids;
    }

    /** Columns, keys and declared foreign keys of the in-scope tables, read in a few set-based queries. */
    private record Facts(Map<Long, List<Column>> columns, Map<Long, List<String>> primaryKeys,
                         Map<Long, Set<String>> uniqueColumns, Map<Long, List<Set<String>>> uniqueSets,
                         Map<Long, Set<String>> foreignKeyColumns, List<ForeignKey> foreignKeys) {

        boolean unique(long tableId, List<String> columnNames) {
            Set<String> set = new HashSet<>(columnNames);
            return uniqueSets.getOrDefault(tableId, List.of()).stream().anyMatch(set::containsAll);
        }
    }

    private Facts facts(Set<Long> tableIds) {
        Facts facts = new Facts(new HashMap<>(), new HashMap<>(), new HashMap<>(), new HashMap<>(), new HashMap<>(),
                new ArrayList<>());
        List<Long> ids = List.copyOf(tableIds);
        for (int i = 0; i < ids.size(); i += 1000) {
            List<Long> chunk = ids.subList(i, Math.min(ids.size(), i + 1000));
            jdbc.sql("select table_id, name, data_type from bi_column where table_id in (:ids) order by ordinal")
                    .param("ids", chunk)
                    .query(rs -> {
                        facts.columns().computeIfAbsent(rs.getLong("table_id"), k -> new ArrayList<>())
                                .add(new Column(rs.getString("name"), rs.getString("data_type")));
                    });
            jdbc.sql("""
                            select table_id, name, constraint_type, columns, ref_table_canonical_id, ref_columns,
                                   definition
                            from bi_constraint where table_id in (:ids)
                              and constraint_type in ('PRIMARY_KEY', 'UNIQUE', 'FOREIGN_KEY')
                            order by table_id, name""")
                    .param("ids", chunk)
                    .query(rs -> {
                        long table = rs.getLong("table_id");
                        List<String> columns = RelationshipRepository.textArray(rs, "columns");
                        switch (rs.getString("constraint_type")) {
                            case "PRIMARY_KEY" -> {
                                facts.primaryKeys().put(table, columns);
                                addUnique(facts, table, columns);
                            }
                            case "UNIQUE" -> addUnique(facts, table, columns);
                            default -> {
                                facts.foreignKeyColumns().computeIfAbsent(table, k -> new HashSet<>())
                                        .addAll(columns);
                                if (rs.getString("ref_table_canonical_id") != null) {
                                    facts.foreignKeys().add(new ForeignKey(table, rs.getString("name"), columns,
                                            rs.getString("ref_table_canonical_id"),
                                            RelationshipRepository.textArray(rs, "ref_columns"),
                                            rs.getString("definition")));
                                }
                            }
                        }
                    });
            jdbc.sql("""
                            select table_id, columns from bi_index
                            where table_id in (:ids) and is_unique and cardinality(columns) > 0
                              and coalesce(definition, '') not ilike '% where %'""")
                    .param("ids", chunk)
                    .query(rs -> {
                        addUnique(facts, rs.getLong("table_id"), RelationshipRepository.textArray(rs, "columns"));
                    });
        }
        return facts;
    }

    private static void addUnique(Facts facts, long table, List<String> columns) {
        facts.uniqueSets().computeIfAbsent(table, k -> new ArrayList<>()).add(Set.copyOf(columns));
        if (columns.size() == 1) {
            facts.uniqueColumns().computeIfAbsent(table, k -> new HashSet<>()).add(columns.getFirst());
        }
    }
}
