package com.easybi.knowledge;

import com.easybi.ai.AiIntegrationTest;
import com.easybi.catalog.scan.ScanService.ScanType;
import com.easybi.graph.query.GraphApi.Hop;
import com.easybi.graph.query.JoinPathService;
import com.easybi.profile.ProfileService;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpSession;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;

/** Join checks against the data, and the join path stewards prefer where Ask would have to ask. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class KnowledgeJoinsIT extends AiIntegrationTest {

    @Autowired
    private ProfileService profiles;

    @Autowired
    private JoinPreferenceService preferences;

    @Autowired
    private JoinPathService joinPaths;

    @BeforeAll
    void createFixture() {
        sourceFixture.execute("""
                drop schema if exists graphjoin cascade;
                create schema graphjoin;
                create table graphjoin.account (code text primary key, name text);
                insert into graphjoin.account select 'AC-' || lpad(g::text, 3, '0'), 'Account ' || g
                    from generate_series(1, 20) g;
                create table graphjoin.invoice (id int primary key, acct_no text, amount int);
                insert into graphjoin.invoice select g, 'AC-' || lpad((1 + g % 12)::text, 3, '0'), g * 10
                    from generate_series(1, 30) g;
                create table graphjoin.payment (id int primary key, invoice_id int, ref_id int);
                insert into graphjoin.payment select g, g, 1 + g % 8 from generate_series(1, 10) g;
                create table graphjoin.ledger (id int primary key, payment_id int);
                insert into graphjoin.ledger select g, 500 + g from generate_series(1, 20) g;
                create table graphjoin.site (id int primary key, name text);
                insert into graphjoin.site values (1, 'North'), (2, 'South'), (3, 'East');
                create table graphjoin.shipment (id int primary key, from_site int, to_site int);
                insert into graphjoin.shipment select g, 1 + g % 3, 1 + (g + 1) % 3 from generate_series(1, 6) g;
                """);
        scans.runScanNow(ScanType.INCREMENTAL, "test");
    }

    @AfterAll
    void dropFixture() {
        sourceFixture.execute("drop schema if exists graphjoin cascade");
        scans.runScanNow(ScanType.INCREMENTAL, "test");
    }

    private long schemaId() {
        return platform.sql("select id from bi_schema where name = 'graphjoin'").query(Long.class).single();
    }

    private MockHttpSession session(String role) {
        String name = unique("joiner");
        createUser(admin, name, role);
        return login(name, TEST_PASSWORD);
    }

    private JsonNode relationship(String sourceTable, String sourceColumn) {
        return platform.sql("""
                        select r.id, r.discovery_method, r.state, r.confidence, r.evidence::text as evidence,
                               tt.name as target
                        from bi_relationship r join bi_table st on st.id = r.source_table_id
                        join bi_table tt on tt.id = r.target_table_id join bi_schema s on s.id = st.schema_id
                        where s.name = 'graphjoin' and st.name = ? and r.source_columns[1] = ?""")
                .params(sourceTable, sourceColumn)
                .query((rs, i) -> {
                    var node = json.createObjectNode().put("id", rs.getLong("id"))
                            .put("method", rs.getString("discovery_method")).put("state", rs.getString("state"))
                            .put("confidence", rs.getDouble("confidence")).put("target", rs.getString("target"));
                    node.set("evidence", json.readTree(rs.getString("evidence")));
                    return (JsonNode) node;
                })
                .optional().orElse(null);
    }

    private JsonNode awaitCheck(MockHttpSession session, long id) throws InterruptedException {
        for (int i = 0; i < 150; i++) {
            JsonNode job = body(get(session, "/api/knowledge/join-checks/" + id), 200);
            if (!"RUNNING".equals(job.get("status").asString())) {
                return job;
            }
            Thread.sleep(200);
        }
        throw new AssertionError("The join check did not finish");
    }

    @Test
    void theDataConfirmsOrWeakensSuggestedJoinsAndRevealsJoinsTheNamesHide() throws InterruptedException {
        MockHttpSession dataAdmin = session("DATA_ADMIN");
        long schema = schemaId();
        List<Long> tables = platform.sql("select id from bi_table where schema_id = ?").param(schema)
                .query(Long.class).list();
        profiles.profileMissing("test", tables);

        JsonNode invoiceJoin = relationship("payment", "invoice_id");
        JsonNode ledgerJoin = relationship("ledger", "payment_id");
        assertThat(invoiceJoin).as("suggested by name").isNotNull();
        assertThat(invoiceJoin.get("method").asString()).isEqualTo("NAME_INFERENCE");
        assertThat(ledgerJoin).isNotNull();
        assertThat(relationship("invoice", "acct_no")).as("the name says nothing").isNull();

        assertThat(post(session("DATA_STEWARD"), "/api/knowledge/join-checks", Map.of("schemaId", schema)))
                .hasStatus(403);
        assertThat(post(dataAdmin, "/api/knowledge/join-checks", Map.of())).hasStatus(400);
        JsonNode started = body(post(dataAdmin, "/api/knowledge/join-checks", Map.of("schemaId", schema)), 202);
        JsonNode done = awaitCheck(dataAdmin, started.get("id").asLong());
        assertThat(done.get("status").asString()).isEqualTo("SUCCEEDED");
        assertThat(done.get("scored").asInt()).isGreaterThanOrEqualTo(2);
        assertThat(done.get("added").asInt()).as(platform.sql("""
                select string_agg(st.name || '.' || r.source_columns[1] || '>' || tt.name || '.' || r.target_columns[1]
                                  || ' ' || r.evidence::text, '; ')
                from bi_relationship r join bi_table st on st.id = r.source_table_id
                join bi_table tt on tt.id = r.target_table_id where r.discovery_method = 'VALUE_PROFILE'""")
                .query(String.class).single()).isEqualTo(1);
        assertThat(done.get("checked").asInt()).isPositive();

        JsonNode confirmed = relationship("payment", "invoice_id");
        assertThat(confirmed.get("confidence").asDouble()).isEqualTo(0.95);
        assertThat(confirmed.get("evidence").get("valueOverlap").get("ratio").asDouble()).isEqualTo(1.0);
        assertThat(confirmed.get("state").asString()).as("still for a reviewer").isEqualTo("PENDING_REVIEW");
        JsonNode weakened = relationship("ledger", "payment_id");
        assertThat(weakened.get("confidence").asDouble()).isLessThanOrEqualTo(0.2);
        assertThat(weakened.get("evidence").get("valueOverlap").get("matched").asInt()).isZero();

        JsonNode found = relationship("invoice", "acct_no");
        assertThat(found).as("found in the data").isNotNull();
        assertThat(found.get("method").asString()).isEqualTo("VALUE_PROFILE");
        assertThat(found.get("target").asString()).isEqualTo("account");
        assertThat(found.get("state").asString()).isEqualTo("PENDING_REVIEW");
        assertThat(found.get("evidence").get("valueOverlap").get("checked").asInt()).isEqualTo(12);
        assertThat(relationship("payment", "ref_id")).as("numbers matching by chance are not suggested").isNull();

        JsonNode inbox = body(get(dataAdmin, "/api/knowledge/inbox?type=JOIN&schemaId=" + schema + "&size=100"), 200);
        List<String> details = new java.util.ArrayList<>();
        inbox.get("items").forEach(i -> details.add(i.get("title").asString() + " | " + i.get("detail").asString()));
        assertThat(details).contains("invoice.acct_no = account.code | Found in the data · 100% of 12 values found "
                + "on the other side");
        assertThat(details).anyMatch(d -> d.startsWith("payment.invoice_id = invoice.id | Found by name inference · "
                + "100% of 10 values"));

        JsonNode list = body(get(session("DATA_STEWARD"), "/api/knowledge/join-checks?schemaId=" + schema), 200);
        assertThat(list.get(0).get("id").asLong()).isEqualTo(started.get("id").asLong());

        // A second run finds nothing new (the suggestion is known now) and re-scores.
        JsonNode again = awaitCheck(dataAdmin, body(post(dataAdmin, "/api/knowledge/join-checks",
                Map.of("schemaId", schema)), 202).get("id").asLong());
        assertThat(again.get("added").asInt()).isZero();

        // A later scan keeps the data's evidence on name-inferred suggestions.
        scans.runScanNow(ScanType.INCREMENTAL, "test");
        JsonNode afterScan = relationship("payment", "invoice_id");
        assertThat(afterScan.get("evidence").has("valueOverlap")).isTrue();
        assertThat(afterScan.get("confidence").asDouble()).isEqualTo(0.95);
    }

    @Test
    void stewardsPreferOneOfTheEquallyShortPathsAndSeeWhereAskAsked() {
        MockHttpSession steward = session("DATA_STEWARD");
        long schema = schemaId();
        long from = body(post(steward, "/api/knowledge/joins", Map.of("schemaId", schema,
                "text", "shipment.from_site = site.id")), 201).get("id").asLong();
        long to = body(post(steward, "/api/knowledge/joins", Map.of("schemaId", schema,
                "text", "shipment.to_site = site.id")), 201).get("id").asLong();
        long shipment = tableId("graphjoin", "shipment");
        long site = tableId("graphjoin", "site");

        platform.sql("""
                        insert into ask_clarification (owner_id, workspace_id, question, prompt, options, paths, chosen)
                        values (?, ?, 'Shipments per site', 'There is more than one way to join shipment to site.',
                                cast(? as jsonb), cast(? as jsonb), 1)""")
                .params(userId(admin), workspace,
                        "[\"shipment.from_site → site.id\", \"shipment.to_site → site.id\"]",
                        "[[" + from + "], [" + to + "]]")
                .update();
        JsonNode asked = body(get(steward, "/api/knowledge/join-ambiguities?schemaId=" + schema), 200);
        assertThat(asked).hasSize(1);
        JsonNode ambiguity = asked.get(0);
        assertThat(List.of(ambiguity.get("fromTableId").asLong(), ambiguity.get("toTableId").asLong()))
                .containsExactlyInAnyOrder(shipment, site);
        assertThat(ambiguity.get("options")).hasSize(2);
        assertThat(ambiguity.get("chosen").get(1).asInt()).isEqualTo(1);
        assertThat(ambiguity.get("asked").asInt()).isEqualTo(1);
        assertThat(ambiguity.get("preferred").isNull()).isTrue();
        assertThat(body(get(steward, "/api/knowledge/join-ambiguities?schemaId=999999"), 200)).isEmpty();

        assertThat(post(steward, "/api/knowledge/join-preferences", Map.of())).hasStatus(400);
        assertThat(detail(post(steward, "/api/knowledge/join-preferences",
                Map.of("relationshipIds", List.of(from, to))), 400)).contains("one path");
        JsonNode preference = body(post(steward, "/api/knowledge/join-preferences",
                Map.of("relationshipIds", List.of(to), "note", " Deliveries count where they arrive ")), 201);
        assertThat(preference.get("path").get("description").asString()).contains("to_site");
        assertThat(preference.get("note").asString()).isEqualTo("Deliveries count where they arrive");
        assertThat(preference.get("verified").asBoolean()).isTrue();
        assertThat(body(get(steward, "/api/knowledge/join-ambiguities?schemaId=" + schema), 200).get(0)
                .get("preferred").asInt()).isEqualTo(1);

        // Choosing again replaces the preference of the same two tables.
        JsonNode replaced = body(post(steward, "/api/knowledge/join-preferences",
                Map.of("relationshipIds", List.of(from))), 201);
        assertThat(replaced.get("id").asLong()).isEqualTo(preference.get("id").asLong());
        JsonNode listed = body(get(steward, "/api/knowledge/join-preferences?schemaId=" + schema), 200);
        assertThat(listed).hasSize(1);
        assertThat(listed.get(0).get("path").get("relationshipIds").get(0).asLong()).isEqualTo(from);

        // Ask reads the preference: between these two tables, and on paths that pass through both.
        assertThat(preferences.preferredBetween(Set.of(shipment, site, 999_999L)))
                .isEqualTo(Map.of(List.of(Math.min(shipment, site), Math.max(shipment, site)), List.of(from)));
        assertThat(preferences.preferredBetween(Set.of(shipment))).isEmpty();
        assertThat(preferences.preferredBetween(Set.of())).isEmpty();
        assertThat(preferences.preferredAmong(joinPaths.find(shipment, site, false, false)).hops())
                .extracting(Hop::relationshipId).containsExactly(from);

        // A pending suggestion cannot be preferred.
        JsonNode pending = relationship("payment", "invoice_id");
        assertThat(detail(post(steward, "/api/knowledge/join-preferences",
                Map.of("relationshipIds", List.of(pending.get("id").asLong()))), 400)).contains("verified");

        assertThat(get(session("ANALYST"), "/api/knowledge/join-preferences")).hasStatus(403);
        assertThat(delete(steward, "/api/knowledge/join-preferences/" + replaced.get("id").asLong()))
                .hasStatus(204);
        assertThat(body(get(steward, "/api/knowledge/join-preferences"), 200)).isEmpty();
        assertThat(delete(steward, "/api/knowledge/join-preferences/" + replaced.get("id").asLong()))
                .hasStatus(404);
        platform.sql("delete from ask_clarification where question = 'Shipments per site'").update();
    }
}
