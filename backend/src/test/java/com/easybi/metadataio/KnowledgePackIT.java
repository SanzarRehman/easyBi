package com.easybi.metadataio;

import static com.easybi.metadataio.MetadataHttp.download;
import static com.easybi.metadataio.MetadataHttp.text;
import static com.easybi.metadataio.MetadataHttp.upload;
import static org.assertj.core.api.Assertions.assertThat;

import com.easybi.graph.GraphTestSupport;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Knowledge packs: a connection's reviewed knowledge goes out as one file and comes back through a dry-run plan that
 * names every change, then an apply that restores it (reviewed by the importer); a second import changes nothing.
 */
class KnowledgePackIT extends GraphTestSupport {

    private static final String IMPORT = "/api/metadata/knowledge/import";
    private static final String EXPORT = "/api/metadata/knowledge/export?connection=test";

    @Override
    protected List<String> fixtureSchemas() {
        return List.of("graphkpack");
    }

    @Override
    protected String fixtureSql() {
        return """
                create schema graphkpack;
                create table graphkpack.shop (id int primary key, name varchar(50));
                create table graphkpack.sale (id int primary key, shop_id int, state char(1), amount numeric(10, 2));
                create table graphkpack.sale_line (id int primary key, sale_id int, qty int);
                """;
    }

    @AfterEach
    void clean() {
        platform.sql("delete from ask_example").update();
        platform.sql("delete from knowledge_schema_setting where schema_id = ?").param(schemaId()).update();
        platform.sql("delete from knowledge_join_preference where table_a in (select id from bi_table where schema_id = ?)")
                .param(schemaId()).update();
        platform.sql("""
                update bi_table set ai_status = 'NONE', ai_description = null, ai_kind = null, ai_grain = null
                where schema_id = ?""").param(schemaId()).update();
        platform.sql("""
                update bi_column set ai_status = 'NONE', ai_description = null, ai_values = null
                where table_id in (select id from bi_table where schema_id = ?)""").param(schemaId()).update();
    }

    private JsonNode approvedTerm(String name) {
        Map<String, Object> body = new HashMap<>();
        body.put("name", unique(name));
        body.put("definition", "Definition of " + name);
        JsonNode term = body(post(admin, "/api/glossary/terms", body), 201);
        body(post(admin, "/api/glossary/terms/" + term.get("id").asLong() + "/submit", Map.of()), 200);
        body(post(admin, "/api/glossary/terms/" + term.get("id").asLong() + "/approve", Map.of()), 200);
        return term;
    }

    private long schemaId() {
        return platform.sql("select id from bi_schema where source_id = 'test' and name = 'graphkpack'")
                .query(Long.class).single();
    }

    private long columnId(String table, String column) {
        return platform.sql("select id from bi_column where table_id = ? and name = ?")
                .params(tableId("graphkpack", table), column).query(Long.class).single();
    }

    private Map<String, Object> tableRow(String table) {
        return platform.sql("""
                        select ai_status, ai_description, ai_kind, ai_grain, ai_reviewed_by from bi_table where id = ?""")
                .param(tableId("graphkpack", table)).query().singleRow();
    }

    private Map<String, Object> columnRow(String table, String column) {
        return platform.sql("""
                        select ai_status, ai_description, ai_unit, ai_values::text as vals from bi_column where id = ?""")
                .param(columnId(table, column)).query().singleRow();
    }

    private static List<JsonNode> rows(JsonNode job, String sheet) {
        List<JsonNode> rows = new ArrayList<>();
        job.get("plan").forEach(r -> {
            if (sheet.equals(r.get("sheet").asString())) {
                rows.add(r);
            }
        });
        return rows;
    }

    private static JsonNode row(JsonNode job, String sheet, String refPart) {
        return rows(job, sheet).stream().filter(r -> r.get("ref").asString().contains(refPart)).findFirst()
                .orElseThrow(() -> new AssertionError("No " + sheet + " row for " + refPart + " in " + job));
    }

    private static JsonNode find(JsonNode array, String field, String value) {
        for (JsonNode node : array) {
            if (value.equals(node.get(field).asString())) {
                return node;
            }
        }
        throw new AssertionError("No " + field + "=" + value + " in " + array);
    }

    @Test
    void aPackRoundTripsThroughADryRunPlanAndAnApply() {
        // Examples are checked as the importer: a viewer could not read the (draft) dataset.
        MockHttpSession steward = member("CONTRIBUTOR", "DATA_STEWARD");
        // Reviewed knowledge: a table and a column, a verified join, a schema setting and an example.
        platform.sql("""
                        update bi_table set ai_description = 'One row per sale at a shop', ai_kind = 'FACT',
                               ai_grain = 'one sale', ai_status = 'APPROVED' where id = ?""")
                .param(tableId("graphkpack", "sale")).update();
        platform.sql("""
                        update bi_column set ai_description = 'Where the sale is', ai_unit = null,
                               ai_values = '[{"value":"P","meaning":"Paid"},{"value":"R","meaning":"Refunded"}]',
                               ai_status = 'APPROVED' where id = ?""")
                .param(columnId("sale", "state")).update();
        JsonNode join = only(between("graphkpack", "sale", "graphkpack", "shop"));
        body(post(admin, "/api/relationships/" + join.get("id").asLong() + "/approve",
                Map.of("note", "Every sale happens at a shop")), 200);
        body(put(admin, "/api/knowledge/schemas/" + schemaId() + "/ai-use", Map.of("aiUse", "APPROVED_ONLY")), 200);
        JsonNode lineJoin = only(between("graphkpack", "sale_line", "graphkpack", "sale"));
        body(post(admin, "/api/relationships/" + lineJoin.get("id").asLong() + "/approve", Map.of()), 200);
        body(post(steward, "/api/knowledge/join-preferences", Map.of("relationshipIds",
                List.of(lineJoin.get("id").asLong(), join.get("id").asLong()), "note", "Lines roll up to the shop")), 201);
        long dataset = createDataset(admin, ordersDataset("LEFT"));
        body(post(admin, "/api/knowledge/examples", Map.of("workspaceId", workspace,
                "question", "Revenue by order status", "datasetId", dataset,
                "query", Map.of("dimensions", List.of(Map.of("field", "status")),
                        "measures", List.of(Map.of("field", "total_amount", "aggregation", "SUM"))),
                "note", "Revenue is total_amount")), 201);

        JsonNode amountTerm = approvedTerm("Sale amount");
        JsonNode saleTerm = approvedTerm("Sale");
        String rulePath = "/api/glossary/terms/" + amountTerm.get("id").asLong() + "/rule";
        Map<String, Object> rule = new HashMap<>();
        rule.put("kind", "METRIC");
        rule.put("tableId", tableId("graphkpack", "sale"));
        rule.put("expression", "SUM([amount])");
        body(put(admin, rulePath, rule), 200);
        long relation = body(post(admin, "/api/glossary/terms/" + amountTerm.get("id").asLong() + "/relations",
                Map.of("toTermId", saleTerm.get("id").asLong(), "relation", "MEASURES")), 201).get("id").asLong();
        String amountKey = amountTerm.get("key").asString();

        // Export: stewards only; the file holds the reviewed knowledge and nothing unreviewed.
        assertThat(get(member("VIEWER", "ANALYST"), EXPORT)).hasStatus(403);
        assertThat(get(steward, "/api/metadata/knowledge/export?connection=nope")).hasStatus(404);
        byte[] file = download(mvc, steward, EXPORT);
        JsonNode pack = json.readTree(text(file));
        assertThat(pack.get("format").asString()).isEqualTo("easybi-knowledge-pack");
        assertThat(pack.get("connection").asString()).isEqualTo("test");
        assertThat(find(pack.get("schemas"), "schema", "graphkpack").get("aiUse").asString())
                .isEqualTo("APPROVED_ONLY");
        JsonNode sale = find(pack.get("tables"), "table", "sale");
        assertThat(sale.get("kind").asString()).isEqualTo("FACT");
        assertThat(sale.get("columns")).hasSize(1);
        assertThat(sale.get("columns").get(0).get("values").toString()).contains("Refunded");
        assertThat(pack.get("tables").toString()).doesNotContain("\"shop\"");
        JsonNode packed = null;
        for (JsonNode r : pack.get("relationships")) {
            if ("graphkpack".equals(r.get("from").get("schema").asString())) {
                packed = r;
            }
        }
        assertThat(packed).isNotNull();
        assertThat(packed.get("state").asString()).isEqualTo("VERIFIED");
        assertThat(pack.get("joinPreferences")).hasSize(1);
        assertThat(pack.get("joinPreferences").get(0).get("path")).hasSize(2);
        assertThat(pack.get("joinPreferences").get(0).get("note").asString()).isEqualTo("Lines roll up to the shop");
        JsonNode example = find(pack.get("examples"), "question", "Revenue by order status");
        assertThat(example.get("dataset").isNull()).isFalse();
        assertThat(example.get("query").has("datasetId")).as("the dataset is named by key").isFalse();
        assertThat(sale.get("columns").get(0).has("role")).as("written without empty values").isFalse();

        JsonNode meaning = find(pack.get("ontology"), "term", amountKey);
        assertThat(meaning.get("kind").asString()).isEqualTo("METRIC");
        assertThat(meaning.get("table").get("table").asString()).isEqualTo("sale");
        assertThat(meaning.get("relations").get(0).get("term").asString()).isEqualTo(saleTerm.get("key").asString());

        // Later edits: the knowledge drifts from the pack.
        assertThat(delete(admin, rulePath)).hasStatus(204);
        assertThat(delete(admin, "/api/glossary/relations/" + relation)).hasStatus(204);
        platform.sql("update bi_table set ai_description = 'Sales', ai_status = 'SUGGESTED' where id = ?")
                .param(tableId("graphkpack", "sale")).update();
        platform.sql("update bi_column set ai_status = 'SUGGESTED', ai_values = null where id = ?")
                .param(columnId("sale", "state")).update();
        body(post(admin, "/api/relationships/" + join.get("id").asLong() + "/reject", Map.of("note", "unsure")), 200);
        body(put(admin, "/api/knowledge/schemas/" + schemaId() + "/ai-use", Map.of("aiUse", "DRAFTS")), 200);
        platform.sql("delete from ask_example").update();
        platform.sql("delete from knowledge_join_preference where table_a in (select id from bi_table where schema_id = ?)")
                .param(schemaId()).update();

        // A dry run names each change and writes nothing.
        assertThat(upload(mvc, member("VIEWER", "ANALYST"), IMPORT, "", "pack.json", file)).hasStatus(403);
        JsonNode plan = body(upload(mvc, steward, IMPORT, "", "pack.json", file), 200);
        assertThat(plan.get("artifact").asString()).isEqualTo("KNOWLEDGE");
        assertThat(row(plan, "schemas", "graphkpack").get("action").asString()).isEqualTo("UPDATE");
        JsonNode tableChange = row(plan, "tables", "graphkpack.sale");
        assertThat(tableChange.get("action").asString()).isEqualTo("UPDATE");
        assertThat(tableChange.get("changes")).extracting(JsonNode::asString).contains("reviewed", "description");
        assertThat(row(plan, "columns", "graphkpack.sale.state").get("changes")).extracting(JsonNode::asString)
                .contains("reviewed", "values");
        assertThat(row(plan, "relationships", "graphkpack.sale").get("changes").toString()).contains("VERIFIED");
        assertThat(row(plan, "joinPreferences", "graphkpack").get("action").asString()).isEqualTo("CREATE");
        JsonNode created = row(plan, "examples", "Revenue by order status");
        assertThat(created.get("action").asString()).as(created.toString()).isEqualTo("CREATE");
        assertThat(row(plan, "ontology", amountKey).get("action").asString()).isEqualTo("CREATE");
        assertThat(row(plan, "relations", amountKey).get("action").asString()).isEqualTo("CREATE");
        assertThat(tableRow("sale").get("ai_description")).isEqualTo("Sales");
        assertThat(platform.sql("select count(*) from ask_example").query(Long.class).single()).isZero();

        // Apply restores it, reviewed by the importer.
        JsonNode applied = body(upload(mvc, steward, IMPORT, "mode=APPLY&skipErrors=true", "pack.json", file), 200);
        assertThat(applied.get("applied").asBoolean()).isTrue();
        Map<String, Object> table = tableRow("sale");
        assertThat(table.get("ai_status")).isEqualTo("APPROVED");
        assertThat(table.get("ai_description")).isEqualTo("One row per sale at a shop");
        assertThat(table.get("ai_reviewed_by")).isNotNull();
        Map<String, Object> column = columnRow("sale", "state");
        assertThat(column.get("ai_status")).isEqualTo("APPROVED");
        assertThat((String) column.get("vals")).contains("Refunded");
        assertThat(only(between("graphkpack", "sale", "graphkpack", "shop")).get("state").asString())
                .isEqualTo("VERIFIED");
        assertThat(platform.sql("select ai_use from knowledge_schema_setting where schema_id = ?").param(schemaId())
                .query(String.class).single()).isEqualTo("APPROVED_ONLY");
        assertThat(platform.sql("select source from ask_example where question = 'Revenue by order status'")
                .query(String.class).single()).isEqualTo("MANUAL");

        assertThat(platform.sql("select expression from glossary_term_rule where term_id = ?")
                .param(amountTerm.get("id").asLong()).query(String.class).single()).isEqualTo("SUM([amount])");
        assertThat(platform.sql("select note from knowledge_join_preference where table_a in "
                + "(select id from bi_table where schema_id = ?)").param(schemaId()).query(String.class).single())
                .isEqualTo("Lines roll up to the shop");
        assertThat(platform.sql("select count(*) from glossary_term_relation where from_term_id = ?")
                .param(amountTerm.get("id").asLong()).query(Long.class).single()).isEqualTo(1);

        // The same pack again: nothing to do for what it restored.
        JsonNode again = body(upload(mvc, steward, IMPORT, "", "pack.json", file), 200);
        for (String sheet : List.of("schemas", "tables", "columns", "relationships", "joinPreferences", "examples",
                "ontology", "relations")) {
            String ref = switch (sheet) {
                case "examples" -> "Revenue by order status";
                case "ontology", "relations" -> amountKey;
                default -> "graphkpack";
            };
            assertThat(row(again, sheet, ref).get("action").asString()).as(sheet).isEqualTo("UNCHANGED");
        }
    }

    @Test
    void aPackForAnotherCatalogReportsWhatItCannotPlace() {
        MockHttpSession steward = member("VIEWER", "DATA_STEWARD");
        ObjectNode pack = json.createObjectNode().put("format", "easybi-knowledge-pack").put("version", 1)
                .put("connection", "test");
        ArrayNode tables = pack.putArray("tables");
        tables.addObject().put("schema", "graphkpack").put("table", "ghost").put("description", "Not here");
        ObjectNode shop = tables.addObject().put("schema", "graphkpack").put("table", "shop")
                .put("description", "A shop").put("kind", "ENTITY");
        shop.putArray("columns").addObject().put("column", "nope").put("description", "Missing column");
        pack.putArray("relationships").addObject()
                .set("from", json.createObjectNode().put("schema", "graphkpack").put("table", "sale")
                        .set("columns", json.createArrayNode().add("amount")))
                .set("to", json.createObjectNode().put("schema", "graphkpack").put("table", "shop")
                        .set("columns", json.createArrayNode().add("id")))
                .put("state", "REJECTED");
        pack.putArray("ontology").addObject().put("term", "no-such-term").put("kind", "MEASURE");
        byte[] file = json.writeValueAsString(pack).getBytes(StandardCharsets.UTF_8);

        JsonNode plan = body(upload(mvc, steward, IMPORT, "", "pack.json", file), 200);
        assertThat(row(plan, "tables", "ghost").get("action").asString()).isEqualTo("ERROR");
        assertThat(row(plan, "tables", "graphkpack.shop").get("action").asString()).isEqualTo("UPDATE");
        assertThat(row(plan, "columns", "shop.nope").get("action").asString()).isEqualTo("ERROR");
        assertThat(row(plan, "relationships", "graphkpack.sale").get("reason").asString()).contains("nothing to reject");
        assertThat(row(plan, "ontology", "no-such-term").get("reason").asString()).contains("glossary");

        // Nothing is applied while a row has an error, unless the errors are skipped.
        JsonNode refused = body(upload(mvc, steward, IMPORT, "mode=APPLY", "pack.json", file), 200);
        assertThat(refused.get("applied").asBoolean()).isFalse();
        assertThat(tableRow("shop").get("ai_description")).isNotEqualTo("A shop");
        body(upload(mvc, steward, IMPORT, "mode=APPLY&skipErrors=true", "pack.json", file), 200);
        assertThat(tableRow("shop").get("ai_kind")).isEqualTo("ENTITY");

        // Another connection by key, a file that is not a pack, or a newer version.
        assertThat(detail(upload(mvc, steward, IMPORT, "connection=nope", "pack.json", file), 400))
                .contains("nope");
        assertThat(detail(upload(mvc, steward, IMPORT, "", "pack.json", "{\"format\":\"x\"}".getBytes()), 400))
                .contains("not a knowledge pack");
        assertThat(detail(upload(mvc, steward, IMPORT, "", "pack.json",
                "{\"format\":\"easybi-knowledge-pack\",\"version\":9}".getBytes()), 400)).contains("version 9");
    }
}
