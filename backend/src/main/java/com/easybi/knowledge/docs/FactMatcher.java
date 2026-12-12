package com.easybi.knowledge.docs;

import com.easybi.glossary.OntologyService;
import com.easybi.glossary.OntologyService.Kind;
import com.easybi.glossary.OntologyService.RuleCheck;
import com.easybi.glossary.OntologyService.RuleRequest;
import com.easybi.knowledge.docs.DocumentApi.FactKind;
import com.easybi.knowledge.docs.FactModel.Clean;
import com.easybi.knowledge.docs.SchemaNames.Column;
import com.easybi.knowledge.docs.SchemaNames.Table;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Matches a fact to the catalog and says what would stop it from being applied: an unknown table or column, a
 * metric whose formula does not compile on its table, a term whose name is taken. CHANGE facts may name tables
 * that do not exist yet (that is what a change request adds), so they never have a problem.
 */
final class FactMatcher {

    record Match(Long tableId, String table, Long columnId, String current, String problem) {
    }

    private final JdbcClient jdbc;
    private final SchemaNames names;
    private final OntologyService ontology;

    FactMatcher(JdbcClient jdbc, SchemaNames names, OntologyService ontology) {
        this.jdbc = jdbc;
        this.names = names;
        this.ontology = ontology;
    }

    Match match(FactKind kind, Clean fact) {
        JsonNode p = fact.payload();
        return switch (kind) {
            case TERM -> {
                boolean taken = jdbc.sql("select count(*) from glossary_term where lower(name) = lower(?)")
                        .param(p.path("name").asString()).query(Long.class).single() > 0;
                yield new Match(null, null, null, null, taken
                        ? "A term named “" + p.path("name").asString() + "” exists already" : null);
            }
            case METRIC -> {
                Optional<Table> table = names.table(fact.table());
                if (table.isEmpty()) {
                    yield unknownTable(fact.table());
                }
                RuleCheck check = ontology.checkOnly(new RuleRequest(Kind.METRIC, table.get().id(),
                        p.path("expression").asString(), text(p, "filter"), text(p, "unit")));
                yield new Match(table.get().id(), table.get().name(), null, null,
                        check.ok() ? null : "Formula: " + check.message());
            }
            case TABLE -> names.table(fact.table())
                    .map(t -> new Match(t.id(), t.name(), null, t.description(), null))
                    .orElseGet(() -> unknownTable(fact.table()));
            case COLUMN -> {
                Optional<Table> table = names.table(fact.table());
                if (table.isEmpty()) {
                    yield unknownTable(fact.table());
                }
                Optional<Column> column = names.column(table.get().id(), fact.column());
                yield column.map(c -> new Match(table.get().id(), table.get().name(), c.id(), c.description(), null))
                        .orElseGet(() -> new Match(table.get().id(), table.get().name(), null, null,
                                "There is no column “" + fact.column() + "” in " + table.get().name()));
            }
            case JOIN -> join(p);
            case CHANGE -> {
                Table first = null;
                for (JsonNode name : p.path("tables")) {
                    first = names.table(name.asString()).orElse(null);
                    if (first != null) {
                        break;
                    }
                }
                yield first == null ? new Match(null, null, null, null, null)
                        : new Match(first.id(), first.name(), null, null, null);
            }
        };
    }

    /** Writes the table and column names the catalog has as the catalog spells them (case, schema prefix). */
    void canonical(FactKind kind, ObjectNode p) {
        switch (kind) {
            case METRIC, TABLE -> names.table(p.path("table").asString()).ifPresent(t -> p.put("table", t.name()));
            case COLUMN -> names.table(p.path("table").asString()).ifPresent(t -> {
                p.put("table", t.name());
                names.column(t.id(), p.path("column").asString()).ifPresent(c -> p.put("column", c.name()));
            });
            case JOIN -> {
                side(p, "fromTable", "fromColumns");
                side(p, "toTable", "toColumns");
            }
            case CHANGE -> {
                if (p.path("tables") instanceof ArrayNode tables) {
                    for (int i = 0; i < tables.size(); i++) {
                        int at = i;
                        names.table(tables.get(i).asString()).ifPresent(t -> tables.set(at, t.name()));
                    }
                }
            }
            case TERM -> {
            }
        }
    }

    private void side(ObjectNode p, String tableField, String columnsField) {
        names.table(p.path(tableField).asString()).ifPresent(t -> {
            p.put(tableField, t.name());
            if (p.path(columnsField) instanceof ArrayNode columns) {
                for (int i = 0; i < columns.size(); i++) {
                    int at = i;
                    names.column(t.id(), columns.get(i).asString()).ifPresent(c -> columns.set(at, c.name()));
                }
            }
        });
    }

    private Match join(JsonNode p) {
        Optional<Table> from = names.table(p.path("fromTable").asString());
        Optional<Table> to = names.table(p.path("toTable").asString());
        if (from.isEmpty()) {
            return unknownTable(p.path("fromTable").asString());
        }
        if (to.isEmpty()) {
            return new Match(from.get().id(), from.get().name(), null, null, "There is no table “"
                    + p.path("toTable").asString() + "” in " + names.schema());
        }
        String missing = missing(from.get(), p.path("fromColumns"));
        if (missing == null) {
            missing = missing(to.get(), p.path("toColumns"));
        }
        return new Match(from.get().id(), from.get().name(), null, null, missing);
    }

    private String missing(Table table, JsonNode columns) {
        for (JsonNode c : columns) {
            if (names.column(table.id(), c.asString()).isEmpty()) {
                return "There is no column “" + c.asString() + "” in " + table.name();
            }
        }
        return null;
    }

    private Match unknownTable(String name) {
        return new Match(null, null, null, null, "There is no table “" + name + "” in " + names.schema());
    }

    private static String text(JsonNode p, String field) {
        return p.hasNonNull(field) ? p.path(field).asString() : null;
    }
}
