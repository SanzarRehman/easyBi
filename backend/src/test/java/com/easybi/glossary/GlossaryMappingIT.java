package com.easybi.glossary;

import com.easybi.SemanticTestSupport;
import com.easybi.catalog.scan.ScanService.ScanType;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;

/** Term mappings: adding and removing, reverse lookup, surviving rescans, and catalog search through terms. */
class GlossaryMappingIT extends SemanticTestSupport {

    private static final String TERMS = "/api/glossary/terms";

    private long term(String name, boolean approve, List<String> synonyms) {
        long id = body(post(admin, TERMS, Map.of("name", name, "definition", "Definition of " + name,
                "synonyms", synonyms)), 201).get("id").asLong();
        if (approve) {
            assertThat(post(admin, TERMS + "/" + id + "/submit", Map.of())).hasStatusOk();
            assertThat(post(admin, TERMS + "/" + id + "/approve", Map.of())).hasStatusOk();
        }
        return id;
    }

    private JsonNode map(MockHttpSession session, long term, Map<String, Object> body, int status) {
        return body(post(session, TERMS + "/" + term + "/mappings", body), status);
    }

    private long columnId(long tableId, String column) {
        return platform.sql("select id from bi_column where table_id = ? and name = ?").params(tableId, column)
                .query(Long.class).single();
    }

    private JsonNode termsFor(String type, long id) {
        return body(get(admin, "/api/glossary/mappings?type=" + type + "&id=" + id), 200);
    }

    @Test
    void termsMapToTablesColumnsDatasetsAndFieldsAndAreFoundFromThem() {
        long term = term(unique("Order Value"), true, List.of());
        long orders = tableId("sales", "sales_order");
        long total = columnId(orders, "total_amount");
        long dataset = createDataset(admin, ordersDataset("LEFT"));

        JsonNode afterTable = map(admin, term, Map.of("targetType", "TABLE", "targetId", orders), 200);
        JsonNode mapping = afterTable.get("mappings").get(0);
        assertThat(mapping.get("targetType").asString()).isEqualTo("TABLE");
        assertThat(mapping.get("targetId").asLong()).isEqualTo(orders);
        assertThat(mapping.get("label").asString()).isEqualTo("sales.sales_order");
        assertThat(mapping.get("canonicalId").asString()).isEqualTo("test/sales/sales_order");
        assertThat(mapping.get("targetStatus").asString()).isEqualTo("ACTIVE");
        assertThat(mapping.get("connectionId").isNull()).isFalse();
        assertThat(afterTable.get("version").asInt()).isEqualTo(4);

        map(admin, term, Map.of("targetType", "COLUMN", "targetId", total), 200);
        map(admin, term, Map.of("targetType", "DATASET", "targetId", dataset), 200);
        JsonNode all = map(admin, term, Map.of("targetType", "DATASET_FIELD", "targetId", dataset, "field",
                "total_amount"), 200);
        assertThat(all.get("mappings")).extracting(m -> m.get("label").asString()).contains(
                "sales.sales_order.total_amount", "sales.sales_order");
        JsonNode field = all.get("mappings").findParents("field").stream()
                .filter(m -> "DATASET_FIELD".equals(m.get("targetType").asString())).findFirst().orElseThrow();
        assertThat(field.get("label").asString()).endsWith(".total_amount");
        assertThat(field.get("targetStatus").asString()).isEqualTo("ACTIVE");

        assertThat(map(admin, term, Map.of("targetType", "TABLE", "targetId", orders), 409).get("detail")
                .asString()).contains("already mapped");
        map(admin, term, Map.of("targetType", "TABLE", "targetId", 999999), 400);
        map(admin, term, Map.of("targetType", "COLUMN", "targetId", 999999), 400);
        map(admin, term, Map.of("targetType", "DATASET_FIELD", "targetId", dataset, "field", "nope"), 400);
        map(admin, term, Map.of("targetType", "DATASET_FIELD", "targetId", dataset), 400);
        map(admin, term, Map.of("targetType", "TABLE"), 400);
        map(admin, term, Map.of("targetType", "DATASET", "targetId", 999999), 404);
        assertThat(post(admin, TERMS + "/999999/mappings", Map.of("targetType", "TABLE", "targetId", orders)))
                .hasStatus(404);

        // Reverse lookup, for term chips.
        JsonNode onTable = termsFor("TABLE", orders);
        assertThat(onTable).extracting(t -> t.get("mapping").get("targetType").asString())
                .containsExactlyInAnyOrder("TABLE", "COLUMN");
        assertThat(onTable.get(0).get("termId").asLong()).isEqualTo(term);
        assertThat(onTable.get(0).get("certified").asBoolean()).isFalse();
        assertThat(onTable.get(0).get("status").asString()).isEqualTo("APPROVED");
        assertThat(termsFor("COLUMN", total)).hasSize(1);
        assertThat(termsFor("COLUMN", columnId(orders, "status"))).isEmpty();
        assertThat(termsFor("DATASET", dataset)).extracting(t -> t.get("mapping").get("targetType").asString())
                .containsExactlyInAnyOrder("DATASET", "DATASET_FIELD");
        assertThat(body(mvc.get().uri("/api/glossary/mappings?type=DATASET_FIELD&id={d}&field={f}", dataset,
                "total_amount").session(admin).exchange(), 200)).hasSize(1);
        assertThat(get(admin, "/api/glossary/mappings?type=DATASET_FIELD&id=" + dataset)).hasStatus(400);
        assertThat(get(admin, "/api/glossary/mappings?type=TABLE&id=999999")).hasStatus(404);
        assertThat(get(admin, "/api/glossary/mappings?type=COLUMN&id=999999")).hasStatus(404);
        assertThat(get(admin, "/api/glossary/mappings?type=DATASET&id=999999")).hasStatus(404);
        assertThat(get(admin, "/api/glossary/mappings?type=SCHEMA&id=1")).hasStatus(400);

        // The term list filters by mapped object.
        JsonNode mapped = body(get(admin, TERMS + "?mappedType=COLUMN&mappedId=" + total), 200);
        assertThat(mapped.get("items")).extracting(t -> t.get("id").asLong()).containsExactly(term);
        assertThat(mapped.get("items").get(0).get("mappingCount").asLong()).isEqualTo(4);
        assertThat(body(get(admin, TERMS + "?mappedType=TABLE&mappedId=999999"), 200).get("total").asLong()).isZero();
        assertThat(body(get(admin, TERMS + "?mappedType=DATASET_FIELD&mappedId=" + dataset
                + "&mappedField=total_amount"), 200).get("total").asLong()).isEqualTo(1);
        assertThat(body(get(admin, TERMS + "?mappedType=DATASET&mappedId=" + dataset), 200).get("total").asLong())
                .isEqualTo(1);
        assertThat(get(admin, TERMS + "?mappedType=DATASET_FIELD&mappedId=" + dataset)).hasStatus(400);
        assertThat(body(get(admin, TERMS + "?mappedType=DATASET_FIELD"), 200).get("total").asLong()).isPositive();

        long mappingId = afterTable.get("mappings").get(0).get("id").asLong();
        JsonNode removed = body(delete(admin, TERMS + "/" + term + "/mappings/" + mappingId), 200);
        assertThat(removed.get("mappings")).hasSize(3);
        assertThat(delete(admin, TERMS + "/" + term + "/mappings/" + mappingId)).hasStatus(404);
        assertThat(countAudit("GLOSSARY_MAPPING_ADDED", term)).isEqualTo(4);
        assertThat(countAudit("GLOSSARY_MAPPING_REMOVED", term)).isEqualTo(1);
        assertThat(body(get(admin, TERMS + "/" + term + "/versions"), 200).get(0).get("snapshot").get("mappings"))
                .hasSize(3);
    }

    @Test
    void datasetMappingsFollowDatasetAccess() {
        long term = term(unique("Booking"), false, List.of());
        long dataset = createDataset(admin, ordersDataset("LEFT"));
        map(admin, term, Map.of("targetType", "DATASET", "targetId", dataset), 200);
        map(admin, term, Map.of("targetType", "TABLE", "targetId", tableId("sales", "customer")), 200);

        MockHttpSession outsider = member(null, "DATA_STEWARD");
        map(outsider, term, Map.of("targetType", "DATASET", "targetId", dataset), 404);
        assertThat(get(outsider, "/api/glossary/mappings?type=DATASET&id=" + dataset)).hasStatus(404);
        JsonNode seen = body(get(outsider, TERMS + "/" + term), 200);
        assertThat(seen.get("mappings")).extracting(m -> m.get("targetType").asString()).containsExactly("TABLE");

        MockHttpSession member = member("VIEWER", "ANALYST");
        assertThat(body(get(member, TERMS + "/" + term), 200).get("mappings")).hasSize(1);
        assertThat(post(admin, "/api/datasets/" + dataset + "/publish", Map.of())).hasStatus(204);
        assertThat(body(get(member, TERMS + "/" + term), 200).get("mappings")).hasSize(2);
    }

    @Test
    void mappingsSurviveRescansThatRecreateColumnsAndShowRemovedTables() {
        String schema = unique("gl").toLowerCase();
        sourceFixture.execute("create schema " + schema + "; create table " + schema
                + ".shipment (id int primary key, carrier text)");
        try {
            scans.runScanNow(ScanType.INCREMENTAL, "test");
            long table = tableId(schema, "shipment");
            long carrier = columnId(table, "carrier");
            long term = term(unique("Carrier"), true, List.of());
            map(admin, term, Map.of("targetType", "TABLE", "targetId", table), 200);
            map(admin, term, Map.of("targetType", "COLUMN", "targetId", carrier), 200);

            sourceFixture.execute("alter table " + schema + ".shipment add column weight numeric");
            scans.runScanNow(ScanType.INCREMENTAL, "test");
            long newCarrier = columnId(table, "carrier");
            assertThat(newCarrier).as("a changed table gets new column rows").isNotEqualTo(carrier);

            JsonNode mappings = body(get(admin, TERMS + "/" + term), 200).get("mappings");
            JsonNode column = mappings.findParents("targetType").stream()
                    .filter(m -> "COLUMN".equals(m.get("targetType").asString())).findFirst().orElseThrow();
            assertThat(column.get("targetId").asLong()).isEqualTo(newCarrier);
            assertThat(column.get("tableId").asLong()).isEqualTo(table);
            assertThat(column.get("targetStatus").asString()).isEqualTo("ACTIVE");
            assertThat(column.get("label").asString()).isEqualTo(schema + ".shipment.carrier");
            assertThat(termsFor("COLUMN", newCarrier)).extracting(t -> t.get("termId").asLong())
                    .containsExactly(term);
            assertThat(termsFor("TABLE", table)).hasSize(2);

            sourceFixture.execute("alter table " + schema + ".shipment drop column carrier");
            scans.runScanNow(ScanType.INCREMENTAL, "test");
            JsonNode afterDrop = body(get(admin, TERMS + "/" + term), 200).get("mappings");
            assertThat(afterDrop).extracting(m -> m.get("targetStatus").asString())
                    .containsExactlyInAnyOrder("ACTIVE", "MISSING");
            assertThat(afterDrop.findParents("targetType").stream()
                    .filter(m -> "COLUMN".equals(m.get("targetType").asString())).findFirst().orElseThrow()
                    .get("label").asString()).isEqualTo(schema + ".shipment.carrier");

            sourceFixture.execute("drop table " + schema + ".shipment");
            scans.runScanNow(ScanType.INCREMENTAL, "test");
            JsonNode afterRemoval = body(get(admin, TERMS + "/" + term), 200).get("mappings");
            assertThat(afterRemoval).extracting(m -> m.get("targetStatus").asString()).contains("REMOVED");
            assertThat(map(admin, term, Map.of("targetType", "TABLE", "targetId", table), 409).get("detail")
                    .asString()).contains("removed");
        } finally {
            sourceFixture.execute("drop schema if exists " + schema + " cascade");
            scans.runScanNow(ScanType.INCREMENTAL, "test");
        }
    }

    @Test
    void deprecatedTermsKeepTheirMappingsAndPointAtTheirReplacement() {
        long old = term(unique("Old Revenue"), true, List.of());
        long replacement = term(unique("New Revenue"), true, List.of());
        map(admin, old, Map.of("targetType", "TABLE", "targetId", tableId("sales", "sales_order")), 200);
        JsonNode deprecated = body(post(admin, TERMS + "/" + old + "/deprecate", Map.of("replacementTermId",
                replacement)), 200);
        assertThat(deprecated.get("mappings")).hasSize(1);
        assertThat(deprecated.get("certified").asBoolean()).isFalse();
        long mappingId = deprecated.get("mappings").get(0).get("id").asLong();
        assertThat(delete(admin, TERMS + "/" + old + "/mappings/" + mappingId)).hasStatus(409);
        map(admin, old, Map.of("targetType", "TABLE", "targetId", tableId("sales", "customer")), 409);

        JsonNode chip = termsFor("TABLE", tableId("sales", "sales_order")).findParents("termId").stream()
                .filter(t -> t.get("termId").asLong() == old).findFirst().orElseThrow();
        assertThat(chip.get("status").asString()).isEqualTo("DEPRECATED");
        assertThat(chip.get("replacement").get("id").asLong()).isEqualTo(replacement);
    }

    @Test
    void catalogSearchAlsoReturnsWhatApprovedTermsAreMappedTo() {
        String word = unique("quasarpatron").replace("_", "");
        String synonym = unique("vortexclient").replace("_", "");
        long approved = term(word, true, List.of(synonym));
        long warehouse = tableId("inventory", "warehouse");
        long fullName = columnId(tableId("sales", "customer"), "full_name");
        map(admin, approved, Map.of("targetType", "TABLE", "targetId", warehouse), 200);
        map(admin, approved, Map.of("targetType", "COLUMN", "targetId", fullName), 200);
        long draft = term(unique("nebuladraft").replace("_", ""), false, List.of());
        map(admin, draft, Map.of("targetType", "TABLE", "targetId", tableId("sales", "account")), 200);

        JsonNode byName = body(get(admin, "/api/catalog/search?q=" + word), 200);
        assertThat(byName.get("terms")).extracting(t -> t.get("id").asLong()).containsExactly(approved);
        JsonNode firstTable = byName.get("tables").get(0);
        assertThat(firstTable.get("id").asLong()).isEqualTo(warehouse);
        assertThat(firstTable.get("matchedTerm").get("id").asLong()).isEqualTo(approved);
        assertThat(firstTable.get("matchedTerm").get("name").asString()).isEqualTo(word);
        JsonNode firstColumn = byName.get("columns").get(0);
        assertThat(firstColumn.get("id").asLong()).isEqualTo(fullName);
        assertThat(firstColumn.get("matchedTerm").get("key").asString()).isEqualTo(word);

        JsonNode bySynonym = body(mvc.get().uri("/api/catalog/search?q={q}", "all " + synonym + "s please")
                .session(admin).exchange(), 200);
        assertThat(bySynonym.get("tables").get(0).get("id").asLong()).isEqualTo(warehouse);
        assertThat(bySynonym.get("tables").get(0).get("matchedTerm").get("id").asLong()).isEqualTo(approved);

        JsonNode otherConnection = body(get(admin, "/api/catalog/search?q=" + word + "&connectionId=999999"), 200);
        assertThat(otherConnection.get("tables")).isEmpty();

        JsonNode drafted = body(get(admin, "/api/catalog/search?q=" + draftName(draft)), 200);
        assertThat(drafted.get("terms")).isEmpty();
        assertThat(drafted.get("tables").toString()).doesNotContain("matchedTerm\":{");

        JsonNode plain = body(get(admin, "/api/catalog/search?q=customer"), 200);
        assertThat(plain.get("tables").get(0).get("matchedTerm").isNull()).isTrue();
    }

    private String draftName(long id) {
        return body(get(admin, TERMS + "/" + id), 200).get("name").asString();
    }
}
