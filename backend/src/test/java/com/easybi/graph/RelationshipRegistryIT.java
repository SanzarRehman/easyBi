package com.easybi.graph;

import com.easybi.catalog.scan.ScanService.ScanType;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The relationship registry: declared keys, name inference only inside the graph scope, reviews that survive
 * rescans, human-defined relationships, roles, and the dataset publish guard.
 */
class RelationshipRegistryIT extends GraphTestSupport {

    @Override
    protected List<String> fixtureSchemas() {
        return List.of("graphreg", "outgraph");
    }

    @Override
    protected String fixtureSql() {
        return """
                create schema graphreg;
                create table graphreg.customer (id int primary key, name varchar(50), region varchar(10));
                create table graphreg.invoice (id int primary key, customer_id int, amount numeric(10, 2));
                create table graphreg.payment (id int primary key, invoice_id int references graphreg.invoice (id),
                    paid numeric(10, 2));
                create table graphreg.shipment (id int primary key, invoice_id bigint, carrier varchar(20));
                create table graphreg.act_re_procdef (id_ varchar(64) primary key, key_ varchar(255));
                create table graphreg.act_ru_execution (id_ varchar(64) primary key, proc_def_id_ varchar(64));
                create table graphreg.region_lookup (code varchar(10) primary key, label varchar(50));
                insert into graphreg.customer values (1, 'Ann', 'NORTH'), (2, 'Bob', 'SOUTH');
                insert into graphreg.invoice values (10, 1, 100), (11, 2, 50);
                create schema outgraph;
                create table outgraph.customer (id int primary key, name varchar(50));
                create table outgraph.invoice (id int primary key, customer_id int,
                    other_id int references outgraph.customer (id));
                """;
    }

    @Test
    void declaredKeysAreVerifiedAndNamesBecomeCandidatesOnlyInScope() {
        JsonNode fk = only(between("graphreg", "payment", "graphreg", "invoice"));
        assertThat(fk.get("method").asString()).isEqualTo("DATABASE_CONSTRAINT");
        assertThat(fk.get("state").asString()).isEqualTo("VERIFIED");
        assertThat(fk.get("confidence").asDouble()).isEqualTo(1.0);
        assertThat(fk.get("cardinality").asString()).isEqualTo("MANY_TO_ONE");
        assertThat(fk.get("source").get("columns").get(0).asString()).isEqualTo("invoice_id");
        assertThat(fk.get("key").asString()).matches("[a-z][a-z0-9_.-]{0,79}");

        JsonNode candidate = only(between("graphreg", "invoice", "graphreg", "customer"));
        assertThat(candidate.get("method").asString()).isEqualTo("NAME_INFERENCE");
        assertThat(candidate.get("state").asString()).isEqualTo("PENDING_REVIEW");
        assertThat(candidate.get("confidence").asDouble()).isBetween(0.3, 0.95);
        assertThat(candidate.get("evidence").get("rule").asString()).isEqualTo("COLUMN_SUFFIX_MATCHES_TABLE");

        JsonNode camunda = only(between("graphreg", "act_ru_execution", "graphreg", "act_re_procdef"));
        assertThat(camunda.get("source").get("columns").get(0).asString()).isEqualTo("proc_def_id_");
        assertThat(between("graphreg", "payment", "graphreg", "invoice")).as("no candidate duplicates the key")
                .hasSize(1);

        assertThat(relationships(admin, "schemaId=" + schemaId("outgraph"))).as("outside the scope").isEmpty();
        assertThat(relationships(admin, "state=PENDING_REVIEW&minConfidence=0.3"))
                .allSatisfy(r -> assertThat(r.get("source").get("schema").asString()).isNotEqualTo("hr"));
        assertThat(relationships(admin, "method=DATABASE_CONSTRAINT&state=VERIFIED")).isNotEmpty()
                .allSatisfy(r -> assertThat(r.get("method").asString()).isEqualTo("DATABASE_CONSTRAINT"));
    }

    @Test
    void discoveryIsIdempotentAndRejectionsSurviveRescans() {
        long before = countRows("select count(*) from bi_relationship");
        scans.runScanNow(ScanType.FULL, "test");
        assertThat(countRows("select count(*) from bi_relationship")).isEqualTo(before);

        JsonNode candidate = only(between("graphreg", "shipment", "graphreg", "invoice"));
        long id = candidate.get("id").asLong();
        JsonNode rejected = body(post(admin, "/api/relationships/" + id + "/reject", Map.of("note", "Not a key")),
                200);
        assertThat(rejected.get("state").asString()).isEqualTo("REJECTED");
        assertThat(rejected.get("note").asString()).isEqualTo("Not a key");
        assertThat(countAudit("RELATIONSHIP_REJECTED", id)).isEqualTo(1);

        scans.runScanNow(ScanType.FULL, "test");
        JsonNode after = only(between("graphreg", "shipment", "graphreg", "invoice"));
        assertThat(after.get("id").asLong()).isEqualTo(id);
        assertThat(after.get("state").asString()).as("a rejected candidate stays rejected").isEqualTo("REJECTED");
        assertThat(relationships(admin, "state=REJECTED")).extracting(r -> r.get("id").asLong()).contains(id);
    }

    @Test
    void reviewersApproveEditDefineAndDelete() {
        MockHttpSession analyst = member(null, "ANALYST");
        MockHttpSession steward = member(null, "DATA_STEWARD");
        JsonNode candidate = only(between("graphreg", "act_ru_execution", "graphreg", "act_re_procdef"));
        long id = candidate.get("id").asLong();

        assertThat(body(get(analyst, "/api/relationships/" + id), 200).get("id").asLong()).isEqualTo(id);
        assertThat(post(analyst, "/api/relationships/" + id + "/approve", Map.of())).hasStatus(403);
        assertThat(get(member(null, "VIEWER"), "/api/relationships")).hasStatus(403);

        JsonNode approved = body(post(steward, "/api/relationships/" + id + "/approve", Map.of()), 200);
        assertThat(approved.get("state").asString()).isEqualTo("VERIFIED");
        assertThat(approved.get("reviewedBy").asString()).isNotBlank();
        assertThat(countAudit("RELATIONSHIP_APPROVED", id)).isEqualTo(1);

        JsonNode edited = body(mvc.patch().uri("/api/relationships/" + id).session(steward)
                .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf())
                .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                .content(toJson(Map.of("cardinality", "ONE_TO_ONE"))).exchange(), 200);
        assertThat(edited.get("cardinality").asString()).isEqualTo("ONE_TO_ONE");
        assertThat(countAudit("RELATIONSHIP_CHANGED", id)).isEqualTo(1);
        assertThat(delete(steward, "/api/relationships/" + id)).as("only human-defined ones").hasStatus(409);

        long customer = tableId("graphreg", "customer");
        long lookup = tableId("graphreg", "region_lookup");
        Map<String, Object> create = new HashMap<>(Map.of("sourceTableId", customer, "sourceColumns",
                List.of("region"), "targetTableId", lookup, "targetColumns", List.of("code"),
                "cardinality", "MANY_TO_ONE", "note", "Region codes"));
        assertThat(post(analyst, "/api/relationships", create)).hasStatus(403);
        JsonNode defined = body(post(steward, "/api/relationships", create), 201);
        assertThat(defined.get("method").asString()).isEqualTo("HUMAN_DEFINED");
        assertThat(defined.get("state").asString()).isEqualTo("VERIFIED");
        long definedId = defined.get("id").asLong();
        assertThat(countAudit("RELATIONSHIP_CREATED", definedId)).isEqualTo(1);
        assertThat(detail(post(steward, "/api/relationships", create), 409)).contains("already");
        assertThat(relationships(steward, "state=ALL&q=GRAPHREG.CUSTOMER")).extracting(r -> r.get("id").asLong())
                .as("q matches schema and table names of either side; state=ALL means any").contains(definedId);
        assertThat(relationships(steward, "q=region")).extracting(r -> r.get("id").asLong()).contains(definedId);
        assertThat(relationships(steward, "q=no_such_name_anywhere")).isEmpty();
        assertThat(relationships(steward, "q=%25")).as("LIKE wildcards are literal").isEmpty();

        create.put("targetColumns", List.of("label", "code"));
        assertThat(post(steward, "/api/relationships", create)).hasStatus(400);
        create.put("targetColumns", List.of("code"));
        create.put("targetTableId", customer);
        create.put("sourceColumns", List.of("id"));
        assertThat(post(steward, "/api/relationships", create)).as("the types differ").hasStatus(400);

        scans.runScanNow(ScanType.FULL, "test");
        assertThat(body(get(steward, "/api/relationships/" + definedId), 200).get("state").asString())
                .as("scans keep human-defined relationships").isEqualTo("VERIFIED");
        assertThat(delete(steward, "/api/relationships/" + definedId)).hasStatus(204);
        assertThat(countAudit("RELATIONSHIP_DELETED", definedId)).isEqualTo(1);
        assertThat(get(steward, "/api/relationships/" + definedId)).hasStatus(404);
        assertThat(get(steward, "/api/relationships?state=NOPE")).hasStatus(400);
    }

    @Test
    void publishingADatasetWithUnverifiedJoinsNeedsAnAcknowledgement() {
        long invoice = tableId("graphreg", "invoice");
        long customer = tableId("graphreg", "customer");
        long dataset = createDataset(admin, Map.of("workspaceId", workspace, "name", unique("Invoices"), "tables",
                List.of(Map.of("alias", "invoice", "tableId", invoice),
                        Map.of("alias", "customer", "tableId", customer, "parentAlias", "invoice",
                                "joinType", "LEFT", "cardinality", "MANY_TO_ONE",
                                "joinColumns", List.of(Map.of("parentColumn", "customer_id",
                                        "childColumn", "id"))))));
        JsonNode detail = body(get(admin, "/api/datasets/" + dataset), 200);
        assertThat(detail.get("unverifiedJoins")).hasSize(1);
        assertThat(detail.get("unverifiedJoins").get(0).get("relationshipState").asString())
                .isEqualTo("PENDING_REVIEW");
        assertThat(detail.get("warnings").toString()).contains("not backed by a verified relationship");

        JsonNode refused = body(post(admin, "/api/datasets/" + dataset + "/publish", Map.of()), 409);
        assertThat(refused.get("unverifiedJoins").get(0).get("alias").asString()).isEqualTo("customer");
        assertThat(refused.get("detail").asString()).contains("acknowledgeUnverifiedJoins");
        assertThat(post(admin, "/api/datasets/" + dataset + "/publish",
                Map.of("acknowledgeUnverifiedJoins", false))).hasStatus(409);

        assertThat(post(admin, "/api/datasets/" + dataset + "/publish",
                Map.of("acknowledgeUnverifiedJoins", true))).hasStatus(204);
        JsonNode relationship = only(between("graphreg", "invoice", "graphreg", "customer"));
        assertThat(relationship.get("state").asString()).isEqualTo("VERIFIED");
        assertThat(countAudit("RELATIONSHIP_ACKNOWLEDGED", relationship.get("id").asLong())).isEqualTo(1);
        assertThat(body(get(admin, "/api/datasets/" + dataset), 200).get("unverifiedJoins")).isEmpty();

        // A join no relationship knows about becomes a human-defined one; a rejected one cannot be acknowledged.
        long lookup = tableId("graphreg", "region_lookup");
        long byRegion = createDataset(admin, Map.of("workspaceId", workspace, "name", unique("Regions"), "tables",
                List.of(Map.of("alias", "customer", "tableId", customer),
                        Map.of("alias", "lookup", "tableId", lookup, "parentAlias", "customer", "joinType", "LEFT",
                                "cardinality", "MANY_TO_ONE", "joinColumns",
                                List.of(Map.of("parentColumn", "region", "childColumn", "code"))))));
        JsonNode unknown = body(get(admin, "/api/datasets/" + byRegion), 200).get("unverifiedJoins").get(0);
        assertThat(unknown.path("relationshipId").isNull() || unknown.path("relationshipId").isMissingNode()).isTrue();
        assertThat(post(admin, "/api/datasets/" + byRegion + "/publish",
                Map.of("acknowledgeUnverifiedJoins", true))).hasStatus(204);
        JsonNode human = only(between("graphreg", "customer", "graphreg", "region_lookup"));
        assertThat(human.get("method").asString()).isEqualTo("HUMAN_DEFINED");
        assertThat(human.get("evidence").toString()).contains("datasetId");

        body(post(admin, "/api/relationships/" + human.get("id").asLong() + "/reject", Map.of()), 200);
        long again = createDataset(admin, Map.of("workspaceId", workspace, "name", unique("Regions"), "tables",
                List.of(Map.of("alias", "customer", "tableId", customer),
                        Map.of("alias", "lookup", "tableId", lookup, "parentAlias", "customer", "joinType", "LEFT",
                                "cardinality", "MANY_TO_ONE", "joinColumns",
                                List.of(Map.of("parentColumn", "region", "childColumn", "code"))))));
        assertThat(detail(post(admin, "/api/datasets/" + again + "/publish",
                Map.of("acknowledgeUnverifiedJoins", true)), 409)).contains("rejected");

        // Foreign-key joins need nothing, as before.
        long payment = tableId("graphreg", "payment");
        long fkJoined = createDataset(admin, Map.of("workspaceId", workspace, "name", unique("Payments"), "tables",
                List.of(Map.of("alias", "payment", "tableId", payment),
                        Map.of("alias", "invoice", "tableId", invoice, "parentAlias", "payment"))));
        assertThat(body(get(admin, "/api/datasets/" + fkJoined), 200).get("unverifiedJoins")).isEmpty();
        assertThat(post(admin, "/api/datasets/" + fkJoined + "/publish", Map.of())).hasStatus(204);
    }

    @Test
    void onlyReviewersAcknowledgeJoinsAndEditsCannotSkipTheGuard() {
        long invoice = tableId("graphreg", "invoice");
        long payment = tableId("graphreg", "payment");
        long customer = tableId("graphreg", "customer");
        long lookup = tableId("graphreg", "region_lookup");
        Map<String, Object> unverifiedJoin = Map.of("alias", "lookup", "tableId", lookup, "parentAlias", "customer",
                "joinType", "LEFT", "cardinality", "MANY_TO_ONE",
                "joinColumns", List.of(Map.of("parentColumn", "name", "childColumn", "label")));

        // A BI developer who administers the workspace may publish, but not vouch for a join for everyone.
        MockHttpSession developer = member("ADMIN", "BI_DEVELOPER");
        String name = unique("Segments");
        long dataset = createDataset(developer, Map.of("workspaceId", workspace, "name", name, "tables",
                List.of(Map.of("alias", "customer", "tableId", customer), unverifiedJoin)));
        assertThat(post(developer, "/api/datasets/" + dataset + "/publish", Map.of())).hasStatus(409);
        assertThat(detail(post(developer, "/api/datasets/" + dataset + "/publish",
                Map.of("acknowledgeUnverifiedJoins", true)), 403)).contains("data steward");
        assertThat(between("graphreg", "customer", "graphreg", "region_lookup"))
                .as("nothing was recorded for customer.name -> region_lookup.label")
                .noneMatch(r -> r.get("source").get("columns").toString().contains("\"name\""));

        // Publishing one table, then editing a join in, would skip the guard: the edit is refused instead.
        String single = unique("Customers");
        long published = createDataset(developer, Map.of("workspaceId", workspace, "name", single, "tables",
                List.of(Map.of("alias", "customer", "tableId", customer))));
        assertThat(post(developer, "/api/datasets/" + published + "/publish", Map.of())).hasStatus(204);
        JsonNode refused = body(put(developer, "/api/datasets/" + published, Map.of("workspaceId", workspace,
                "name", single, "tables", List.of(Map.of("alias", "customer", "tableId", customer),
                        unverifiedJoin))), 409);
        assertThat(refused.get("unverifiedJoins").get(0).get("alias").asString()).isEqualTo("lookup");
        assertThat(refused.get("detail").asString()).contains("published");
        assertThat(body(get(developer, "/api/datasets/" + published), 200).get("tables")).hasSize(1);

        // Verified (foreign-key) joins can still be added to a published dataset, and other edits still work.
        assertThat(put(developer, "/api/datasets/" + published, Map.of("workspaceId", workspace, "name", single,
                "description", "edited", "tables", List.of(Map.of("alias", "payment", "tableId", payment),
                        Map.of("alias", "invoice", "tableId", invoice, "parentAlias", "payment")))))
                .hasStatus(204);

        // A data steward may acknowledge.
        MockHttpSession reviewer = member("ADMIN", "DATA_STEWARD");
        assertThat(post(reviewer, "/api/datasets/" + dataset + "/publish",
                Map.of("acknowledgeUnverifiedJoins", true))).hasStatus(204);
    }

    private long schemaId(String schema) {
        return platform.sql("select id from bi_schema where source_id = 'test' and name = ?").param(schema)
                .query(Long.class).single();
    }
}
