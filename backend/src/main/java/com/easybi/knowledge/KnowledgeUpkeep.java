package com.easybi.knowledge;

import com.easybi.catalog.scan.ScanService.CatalogScanned;
import com.easybi.feed.FeedApi.FeedType;
import com.easybi.feed.FeedApi.NewItem;
import com.easybi.feed.FeedApi.Severity;
import com.easybi.feed.FeedService;
import com.easybi.graph.GraphScope;
import java.sql.Array;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Keeps the knowledge in step with the source. After every scan, for each schema in the graph scope, it compares
 * the tables and their columns with what it saw last time: new tables, tables whose columns changed, removed
 * tables, and the approved or draft glossary terms still mapped to (or computed on) a removed table. A schema with
 * changes gets a {@code knowledge_change} and its stewards a Feed item. Nothing is described or sent to the AI
 * here: preparing the new parts is a separate, deliberate step ({@link KnowledgePrepare}). The first scan a table
 * is seen in only records its columns.
 */
@Component
public class KnowledgeUpkeep {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeUpkeep.class);
    static final int MAX_LISTED = 100;
    static final List<String> STEWARD_ROLES = List.of("PLATFORM_ADMIN", "DATA_ADMIN", "DATA_STEWARD");

    record TableRow(long id, String name, String status, long firstSeenScan, List<String> columns) {
    }

    record State(List<String> columns, boolean active) {
    }

    /** What changed in one schema. */
    record Change(List<Map<String, Object>> newTables, List<Map<String, Object>> changedTables,
                  List<Map<String, Object>> removedTables) {

        boolean isEmpty() {
            return newTables.isEmpty() && changedTables.isEmpty() && removedTables.isEmpty();
        }
    }

    private final JdbcClient jdbc;
    private final GraphScope scope;
    private final FeedService feed;
    private final JsonMapper json;

    public KnowledgeUpkeep(JdbcClient jdbc, GraphScope scope, FeedService feed, JsonMapper json) {
        this.jdbc = jdbc;
        this.scope = scope;
        this.feed = feed;
        this.json = json;
    }

    /** Never fails the scan. */
    @EventListener
    public void afterScan(CatalogScanned scan) {
        try {
            detect(scan.connectionKey(), scan.scanJobId());
        } catch (RuntimeException e) {
            log.warn("Knowledge upkeep after scan {} failed: {}", scan.scanJobId(), e.toString());
        }
    }

    /** Ids of the changes recorded. */
    public List<Long> detect(String connectionKey, long scanJobId) {
        List<Long> recorded = new ArrayList<>();
        record Schema(long id, String name) {
        }
        List<Schema> schemas = jdbc.sql("select id, name from bi_schema where source_id = ? order by name")
                .param(connectionKey).query((rs, i) -> new Schema(rs.getLong("id"), rs.getString("name"))).list();
        for (Schema schema : schemas) {
            if (!scope.accepts(schema.name())) {
                continue;
            }
            Long id = detectSchema(schema.id(), scanJobId);
            if (id != null) {
                recorded.add(id);
            }
        }
        return recorded;
    }

    Long detectSchema(long schemaId, long scanJobId) {
        List<TableRow> tables = jdbc.sql("""
                        select t.id, t.name, t.status, coalesce(t.first_seen_scan, 0) as first_seen,
                               coalesce((select array_agg(c.name order by c.ordinal) from bi_column c
                                         where c.table_id = t.id), '{}') as columns
                        from bi_table t where t.schema_id = ? order by t.name""")
                .param(schemaId)
                .query((rs, i) -> new TableRow(rs.getLong("id"), rs.getString("name"), rs.getString("status"),
                        rs.getLong("first_seen"), strings(rs.getArray("columns"))))
                .list();
        Map<Long, State> states = new HashMap<>();
        jdbc.sql("""
                        select s.table_id, s.columns, s.active from knowledge_table_state s
                        join bi_table t on t.id = s.table_id where t.schema_id = ?""")
                .param(schemaId)
                .query((rs, i) -> states.put(rs.getLong("table_id"),
                        new State(strings(rs.getArray("columns")), rs.getBoolean("active"))))
                .list();
        Change change = compare(tables, states, scanJobId);
        for (TableRow t : tables) {
            boolean active = "ACTIVE".equals(t.status());
            jdbc.sql("""
                            insert into knowledge_table_state (table_id, columns, active, scan_job_id)
                            values (?, ?, ?, ?)
                            on conflict (table_id) do update set columns = excluded.columns, active = excluded.active,
                                scan_job_id = excluded.scan_job_id, updated_at = now()""")
                    .params(t.id(), t.columns().toArray(String[]::new), active, scanJobId).update();
        }
        if (change.isEmpty()) {
            return null;
        }
        List<Long> removedIds = change.removedTables().stream().map(m -> (Long) m.get("id")).toList();
        List<Map<String, Object>> terms = removedIds.isEmpty() ? List.of() : jdbc.sql("""
                        select g.id, g.name, g.status from glossary_term g
                        where g.status <> 'DEPRECATED' and (
                              g.id in (select m.term_id from glossary_term_mapping m where
                                       (m.target_type = 'TABLE' and m.catalog_id in (:ids))
                                    or (m.target_type = 'COLUMN' and m.catalog_id in
                                        (select c.id from bi_column c where c.table_id in (:ids))))
                           or g.id in (select r.term_id from glossary_term_rule r where r.table_id in (:ids)))
                        order by g.name limit 100""")
                .param("ids", removedIds)
                .query((rs, i) -> {
                    Map<String, Object> term = new LinkedHashMap<>();
                    term.put("id", rs.getLong("id"));
                    term.put("name", rs.getString("name"));
                    term.put("status", rs.getString("status"));
                    return term;
                }).list();
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("newTables", cap(change.newTables()));
        details.put("changedTables", cap(change.changedTables()));
        details.put("removedTables", cap(change.removedTables()));
        details.put("affectedTerms", terms);
        Long id = jdbc.sql("""
                        insert into knowledge_change (schema_id, scan_job_id, new_tables, changed_tables,
                            removed_tables, affected_terms, details)
                        values (?, ?, ?, ?, ?, ?, cast(? as jsonb))
                        on conflict (schema_id, scan_job_id) do nothing returning id""")
                .params(schemaId, scanJobId, change.newTables().size(), change.changedTables().size(),
                        change.removedTables().size(), terms.size(), json.writeValueAsString(details))
                .query(Long.class).optional().orElse(null);
        if (id != null) {
            notifyStewards(id, schemaId, change, terms.size());
        }
        return id;
    }

    /**
     * A table is new when this scan saw it first (or it came back after being removed), changed when its column
     * names differ from last time, removed when it was active and is not any more. A table without a recorded state
     * that this scan did not add is a baseline: recorded, not reported.
     */
    static Change compare(List<TableRow> tables, Map<Long, State> states, long scanJobId) {
        List<Map<String, Object>> added = new ArrayList<>();
        List<Map<String, Object>> changed = new ArrayList<>();
        List<Map<String, Object>> removed = new ArrayList<>();
        for (TableRow t : tables) {
            State before = states.get(t.id());
            boolean active = "ACTIVE".equals(t.status());
            if (before == null) {
                if (active && t.firstSeenScan() == scanJobId) {
                    added.add(entry(t, Map.of("columns", t.columns().size())));
                }
                continue;
            }
            if (!active && before.active()) {
                removed.add(entry(t, Map.of()));
            } else if (active && !before.active()) {
                added.add(entry(t, Map.of("columns", t.columns().size(), "returned", true)));
            } else if (active) {
                Set<String> was = new LinkedHashSet<>(before.columns());
                Set<String> now = new LinkedHashSet<>(t.columns());
                List<String> plus = now.stream().filter(c -> !was.contains(c)).toList();
                List<String> minus = was.stream().filter(c -> !now.contains(c)).toList();
                if (!plus.isEmpty() || !minus.isEmpty()) {
                    changed.add(entry(t, Map.of("addedColumns", plus, "removedColumns", minus)));
                }
            }
        }
        return new Change(added, changed, removed);
    }

    private void notifyStewards(long changeId, long schemaId, Change change, int terms) {
        String schema = jdbc.sql("select name from bi_schema where id = ?").param(schemaId).query(String.class)
                .single();
        List<String> parts = new ArrayList<>();
        count(parts, change.newTables().size(), "new table", "new tables");
        count(parts, change.changedTables().size(), "changed table", "changed tables");
        count(parts, change.removedTables().size(), "removed table", "removed tables");
        String title = schema + ": " + String.join(", ", parts);
        String body = (change.newTables().isEmpty() && change.changedTables().isEmpty()
                ? "" : "Describe and review the new parts so questions can use them. ")
                + (terms > 0 ? terms + (terms == 1 ? " glossary term points" : " glossary terms point")
                + " to a removed table. " : "")
                + "Open Knowledge → Changes.";
        Severity severity = terms > 0 || !change.removedTables().isEmpty() ? Severity.WARNING : Severity.INFO;
        List<Long> users = jdbc.sql("""
                        select distinct u.id from app_user u join app_user_role r on r.user_id = u.id
                        where u.enabled and r.role in (:roles)""")
                .param("roles", STEWARD_ROLES).query(Long.class).list();
        for (Long user : users) {
            feed.add(new NewItem(user, FeedType.KNOWLEDGE_CHANGE, title, body, severity, null, null, null, null,
                    false, "knowledge-change:" + changeId));
        }
    }

    private static void count(List<String> parts, int n, String one, String many) {
        if (n > 0) {
            parts.add(n + " " + (n == 1 ? one : many));
        }
    }

    private static Map<String, Object> entry(TableRow t, Map<String, Object> extra) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", t.id());
        m.put("name", t.name());
        m.putAll(extra);
        return m;
    }

    private static List<Map<String, Object>> cap(List<Map<String, Object>> list) {
        return list.size() <= MAX_LISTED ? list : list.subList(0, MAX_LISTED);
    }

    private static List<String> strings(Array array) throws SQLException {
        return array == null ? List.of() : Arrays.asList((String[]) array.getArray());
    }
}
