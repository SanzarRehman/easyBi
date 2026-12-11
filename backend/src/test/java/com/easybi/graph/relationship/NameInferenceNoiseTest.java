package com.easybi.graph.relationship;

import static org.assertj.core.api.Assertions.assertThat;

import com.easybi.graph.relationship.NameInference.Candidate;
import com.easybi.graph.relationship.NameInference.Column;
import com.easybi.graph.relationship.NameInference.Table;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * Name inference against a synthetic catalog shaped like a real process-management database (125 tables, 47
 * declared foreign keys): business tables with legacy ids and process keys, "_migration" copies keyed by their
 * legacy id, Camunda engine tables, code lookups and staging copies. Synthetic on purpose: tests never read a real
 * customer database.
 */
class NameInferenceNoiseTest {

    static final List<String> ENTITIES = List.of("customer", "account", "contract", "invoice", "payment", "product",
            "supplier", "warehouse", "shipment", "employee", "department", "project", "task_item", "document",
            "approval", "request", "case_file", "region", "branch", "vendor", "asset", "budget", "claim", "policy",
            "ticket", "campaign", "lead", "opportunity", "quote", "order_header", "order_line_item", "delivery",
            "return_note", "credit_note", "audit_entry");

    static final List<String> CAMUNDA = List.of("act_re_procdef", "act_re_deployment", "act_ru_execution",
            "act_ru_task", "act_ru_variable", "act_ru_identitylink", "act_ru_job", "act_ru_event_subscr",
            "act_ru_incident", "act_ru_ext_task", "act_ru_batch", "act_ru_meter_log", "act_ru_authorization",
            "act_ru_filter", "act_ge_bytearray", "act_ge_property", "act_hi_procinst", "act_hi_actinst",
            "act_hi_taskinst", "act_hi_varinst", "act_hi_detail", "act_hi_identitylink", "act_hi_comment",
            "act_hi_attachment", "act_hi_op_log", "act_hi_incident", "act_hi_job_log", "act_hi_batch",
            "act_hi_ext_task_log", "act_hi_decinst", "act_re_decision_def", "act_re_decision_req_def",
            "act_re_case_def", "act_ru_case_execution", "act_ru_case_sentry_part", "act_hi_caseinst",
            "act_hi_caseactinst", "act_id_user", "act_id_group", "act_id_membership");

    /** The 125-table catalog; {@code declaredForeignKeys} counts the declared keys (47). */
    record Fixture(List<Table> tables, int declaredForeignKeys, Set<String> truePositives) {
    }

    static Fixture fixture() {
        List<Table> tables = new ArrayList<>();
        Set<String> truePositives = new HashSet<>();
        long[] id = {1};
        int declared = 0;
        // 35 business tables: id key, legacy id, process key, two references (17 of them declared).
        for (int i = 0; i < ENTITIES.size(); i++) {
            String name = ENTITIES.get(i);
            String first = ENTITIES.get((i + 1) % ENTITIES.size());
            String second = ENTITIES.get((i + 3) % ENTITIES.size());
            Set<String> fks = new HashSet<>();
            if (i < 19) {
                fks.add(first + "_id");
                declared++;
            } else {
                truePositives.add(name + "." + first + "_id->" + first);
            }
            truePositives.add(name + "." + second + "_id->" + second);
            tables.add(table(id[0]++, name, business(first, second), List.of("id"), Set.of("id"), fks));
        }
        // 6 migration copies: the same columns, keyed by the legacy id.
        for (int i = 0; i < 6; i++) {
            String name = ENTITIES.get(i);
            tables.add(table(id[0]++, name + "_migration", business(ENTITIES.get((i + 1) % ENTITIES.size()),
                    ENTITIES.get((i + 3) % ENTITIES.size())), List.of("legacy_id"), Set.of("legacy_id"), Set.of()));
        }
        // The process registry is keyed by process_key, which every business table also has.
        tables.add(table(id[0]++, "process_registry", List.of(col("process_key", "varchar(64)"),
                col("label", "text")), List.of("process_key"), Set.of("process_key"), Set.of()));
        // 40 Camunda tables, 30 declared keys among the runtime tables.
        for (String name : CAMUNDA) {
            List<Column> columns = new ArrayList<>(List.of(col("id_", "varchar(64)"), col("rev_", "integer")));
            Set<String> fks = new HashSet<>();
            if (!name.startsWith("act_re_procdef") && !name.startsWith("act_id_") && !name.startsWith("act_ge_")) {
                columns.add(col("proc_def_id_", "varchar(64)"));
                columns.add(col("proc_inst_id_", "varchar(64)"));
                columns.add(col("execution_id_", "varchar(64)"));
                if (name.startsWith("act_ru_") && declared < 47) {
                    fks.add("proc_def_id_");
                    fks.add("execution_id_");
                    declared += 2;
                } else {
                    truePositives.add(name + ".proc_def_id_->act_re_procdef");
                }
            }
            if (name.startsWith("act_re_procdef")) {
                columns.add(col("deployment_id_", "varchar(64)"));
                columns.add(col("key_", "varchar(255)"));
            }
            tables.add(table(id[0]++, name, columns, List.of("id_"), Set.of("id_"), fks));
        }
        // 20 code lookups and 23 staging copies without keys.
        for (int i = 0; i < 20; i++) {
            tables.add(table(id[0]++, "lk_code_" + i, List.of(col("code", "varchar(20)"), col("label", "text")),
                    List.of("code"), Set.of("code"), Set.of()));
        }
        for (int i = 0; i < 23; i++) {
            tables.add(table(id[0]++, "stg_" + ENTITIES.get(i), business(ENTITIES.get((i + 1) % ENTITIES.size()),
                    ENTITIES.get((i + 3) % ENTITIES.size())), List.of(), Set.of(), Set.of()));
        }
        return new Fixture(tables, declared, truePositives);
    }

    private static List<Column> business(String first, String second) {
        return List.of(col("id", "bigint"), col("legacy_id", "varchar(64)"), col("process_key", "varchar(64)"),
                col("name", "text"), col("status", "varchar(20)"), col("created_at", "timestamp"),
                col(first + "_id", "bigint"), col(second + "_id", "bigint"));
    }

    private static Table table(long id, String name, List<Column> columns, List<String> pk, Set<String> unique,
                               Set<String> fk) {
        return new Table(id, "bpa/public/" + name, "public", name, false, columns, pk, unique, fk);
    }

    private static Column col(String name, String type) {
        return new Column(name, type);
    }

    static String describe(Candidate c) {
        return c.source().name() + "." + c.sourceColumn().name() + "->" + c.target().name();
    }

    @Test
    void theFixtureHasTheShapeOfTheRealDatabase() {
        Fixture f = fixture();
        assertThat(f.tables()).hasSize(125);
        assertThat(f.declaredForeignKeys()).isEqualTo(47);
    }

    @Test
    void copiesAmbiguousKeysAndNonIdNamesNoLongerFloodTheReviewQueue() {
        Fixture f = fixture();
        // Before the tightening this fixture gave 626 candidates: 137 from column suffixes and 489 same-name
        // matches (legacy_id into every _migration copy, process_key into the registry, at confidence 0.30-0.75).
        List<Candidate> proposed = NameInference.infer(f.tables(), 100_000, 0.5);
        assertThat(proposed).hasSize(184);
        assertThat(proposed).extracting(Candidate::rule).containsOnly("COLUMN_SUFFIX_MATCHES_TABLE");
        assertThat(proposed).extracting(NameInferenceNoiseTest::describe).containsAll(f.truePositives());
        assertThat(proposed).noneMatch(c -> c.sourceColumn().name().equals("legacy_id"));

        // Below the default floor, same-name matches on names that are not identifiers remain, at low confidence.
        List<Candidate> everything = NameInference.infer(f.tables(), 100_000, 0);
        assertThat(everything).filteredOn(c -> c.rule().equals("SAME_NAME_KEY"))
                .hasSize(64)
                .allSatisfy(c -> {
                    assertThat(c.sourceColumn().name()).isEqualTo("process_key");
                    assertThat(c.confidence()).isEqualTo(0.45);
                });
        assertThat(NameInference.infer(f.tables(), 10, 0.5)).hasSize(10);
    }
}
