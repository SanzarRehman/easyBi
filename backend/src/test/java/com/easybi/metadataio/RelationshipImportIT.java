package com.easybi.metadataio;

import static com.easybi.metadataio.MetadataHttp.csv;
import static com.easybi.metadataio.MetadataHttp.download;
import static com.easybi.metadataio.MetadataHttp.row;
import static com.easybi.metadataio.MetadataHttp.upload;
import static org.assertj.core.api.Assertions.assertThat;

import com.easybi.graph.GraphTestSupport;
import com.easybi.metadataio.io.Table;
import com.easybi.metadataio.io.TabularReader;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;
import tools.jackson.databind.JsonNode;

/** Relationship CSV: export by state and scope; import creates verified human joins and approves candidates. */
class RelationshipImportIT extends GraphTestSupport {

    private static final String IMPORT = "/api/metadata/relationships/import";
    private static final List<String> COLUMNS = List.of("key", "connection", "source_schema", "source_table",
            "source_columns", "target_schema", "target_table", "target_columns", "cardinality", "state", "method",
            "note");

    @Override
    protected List<String> fixtureSchemas() {
        return List.of("graphmio");
    }

    @Override
    protected String fixtureSql() {
        return """
                create schema graphmio;
                create table graphmio.store (id int primary key, name varchar(50));
                create table graphmio.clerk (id int primary key, name varchar(50));
                create table graphmio.sale (id int primary key, store_id int, clerk_ref int, amount numeric(10, 2));
                create table graphmio.refund (id int primary key, sale_id int, amount numeric(10, 2));
                """;
    }

    private static List<String> join(String source, String sourceColumns, String target, String targetColumns,
                                     String cardinality, String note) {
        return row(null, "test", "graphmio", source, sourceColumns, "graphmio", target, targetColumns, cardinality,
                null, null, note);
    }

    private JsonNode state(String source, String target) {
        return only(between("graphmio", source, "graphmio", target));
    }

    @Test
    void importCreatesApprovesAndRefusesRejectedJoinsAndExportRoundTrips() {
        JsonNode storeCandidate = state("sale", "store");
        assertThat(storeCandidate.get("state").asString()).isNotEqualTo("VERIFIED");
        JsonNode refundCandidate = state("refund", "sale");
        body(post(admin, "/api/relationships/" + refundCandidate.get("id").asLong() + "/reject",
                Map.of("note", "Refunds are matched by hand")), 200);

        byte[] file = csv(COLUMNS, List.of(
                join("sale", "clerk_ref", "clerk", "id", "MANY_TO_ONE", "Clerk who rang up the sale"),
                join("store", "id", "sale", "store_id", "ONE_TO_MANY", null), // the candidate, seen from the store
                join("refund", "sale_id", "sale", "id", null, null),
                join("sale", "nope", "clerk", "id", null, null),
                join("sale", "clerk_ref", "no_table", "id", null, null),
                join("sale", "amount", "clerk", "id", "SOMETIMES", null)));

        JsonNode plan = body(upload(mvc, admin, IMPORT, "", "joins.csv", file), 200);
        assertThat(plan.get("plan")).extracting(r -> r.get("action").asString())
                .containsExactly("CREATE", "UPDATE", "CONFLICT", "ERROR", "ERROR", "ERROR");
        assertThat(plan.get("plan").get(2).get("reason").asString()).contains("rejected");
        assertThat(between("graphmio", "sale", "graphmio", "clerk")).isEmpty();

        JsonNode applied = body(upload(mvc, admin, IMPORT, "mode=APPLY&skipErrors=true", "joins.csv", file), 200);
        assertThat(applied.get("applied").asBoolean()).isTrue();
        JsonNode clerk = state("sale", "clerk");
        assertThat(clerk.get("state").asString()).isEqualTo("VERIFIED");
        assertThat(clerk.get("method").asString()).isEqualTo("HUMAN_DEFINED");
        assertThat(clerk.get("note").asString()).isEqualTo("Clerk who rang up the sale");
        JsonNode store = state("sale", "store");
        assertThat(store.get("state").asString()).isEqualTo("VERIFIED");
        assertThat(store.get("cardinality").asString()).isEqualTo("MANY_TO_ONE");
        assertThat(state("refund", "sale").get("state").asString()).isEqualTo("REJECTED");

        JsonNode again = body(upload(mvc, admin, IMPORT, "mode=APPLY&skipErrors=true", "joins.csv", file), 200);
        assertThat(again.get("counts").get("unchanged").asInt()).isEqualTo(2);

        // A changed cardinality is an update.
        byte[] oneToOne = csv(COLUMNS, List.of(join("clerk", "id", "sale", "clerk_ref", "ONE_TO_ONE", null)));
        JsonNode changed = body(upload(mvc, admin, IMPORT, "mode=APPLY", "joins.csv", oneToOne), 200);
        assertThat(changed.get("plan").get(0).get("changes")).extracting(JsonNode::asString)
                .containsExactly("cardinality");
        assertThat(state("sale", "clerk").get("cardinality").asString()).isEqualTo("ONE_TO_ONE");

        Table verified = TabularReader.csv(download(mvc, admin,
                "/api/metadata/relationships/export?connection=test&schema=graphmio"), "csv", 100_000);
        assertThat(verified.rows()).extracting(r -> r.get("source_table") + "->" + r.get("target_table"))
                .containsExactlyInAnyOrder("sale->clerk", "sale->store");
        assertThat(verified.rows()).allSatisfy(r -> assertThat(r.get("key")).isNotNull());
        Table rejected = TabularReader.csv(download(mvc, admin,
                "/api/metadata/relationships/export?schema=graphmio&state=rejected"), "csv", 100_000);
        assertThat(rejected.rows()).extracting(r -> r.get("source_table")).containsExactly("refund");
        Table all = TabularReader.csv(download(mvc, admin, "/api/metadata/relationships/export?state=ALL"), "csv",
                100_000);
        assertThat(all.rows().size()).isGreaterThanOrEqualTo(3);
        assertThat(get(admin, "/api/metadata/relationships/export?state=maybe")).hasStatus(400);

        // Re-importing the export changes nothing.
        byte[] exported = download(mvc, admin, "/api/metadata/relationships/export?connection=test&schema=graphmio");
        JsonNode reimport = body(upload(mvc, admin, IMPORT, "", "export.csv", exported), 200);
        assertThat(reimport.get("plan")).extracting(r -> r.get("action").asString()).containsOnly("UNCHANGED");
    }

    @Test
    void onlyReviewersMayImport() {
        MockHttpSession developer = member(null, "BI_DEVELOPER");
        byte[] file = csv(COLUMNS, List.of(join("sale", "clerk_ref", "clerk", "id", null, null)));
        assertThat(upload(mvc, developer, IMPORT, "", "joins.csv", file)).hasStatus(403);
        assertThat(mvc.get().uri("/api/metadata/relationships/export").session(developer).exchange())
                .hasStatusOk();
        assertThat(detail(upload(mvc, admin, IMPORT, "", "joins.csv", csv(List.of("connection"), List.of())), 400))
                .contains("source_schema");
    }
}
