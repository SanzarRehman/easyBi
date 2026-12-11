package com.easybi.metadataio;

import static com.easybi.metadataio.MetadataHttp.download;
import static com.easybi.metadataio.MetadataHttp.row;
import static com.easybi.metadataio.MetadataHttp.upload;
import static org.assertj.core.api.Assertions.assertThat;

import com.easybi.SemanticTestSupport;
import com.easybi.metadataio.io.Table;
import com.easybi.metadataio.io.TabularReader;
import com.easybi.metadataio.io.TabularWriter;
import com.easybi.metadataio.io.TabularWriter.SheetData;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;
import tools.jackson.databind.JsonNode;

/** Catalog annotations: export of descriptions and term mappings, and their import (no objects are created). */
class CatalogImportIT extends SemanticTestSupport {

    private static final String IMPORT = "/api/metadata/catalog/import";
    private static final List<String> TABLE_COLUMNS = List.of("connection", "schema", "table", "object_type",
            "description", "source_comment", "terms");
    private static final List<String> COLUMN_COLUMNS = List.of("connection", "schema", "table", "column",
            "data_type", "description", "source_comment", "terms");

    @AfterEach
    void forgetDescriptions() {
        platform.sql("""
                update bi_table set ai_description = null, ai_status = 'NONE'
                where id in (select t.id from bi_table t join bi_schema s on s.id = t.schema_id
                             where s.name = 'inventory' and t.name in ('warehouse', 'transfer'))""").update();
        platform.sql("""
                update bi_column set ai_description = null, ai_status = 'NONE'
                where table_id in (select t.id from bi_table t join bi_schema s on s.id = t.schema_id
                                   where s.name = 'inventory' and t.name in ('warehouse', 'transfer'))""").update();
    }

    private static byte[] workbook(List<List<String>> tables, List<List<String>> columns) {
        return TabularWriter.xlsx(List.of(new SheetData("Tables", TABLE_COLUMNS, tables),
                new SheetData("Columns", COLUMN_COLUMNS, columns)));
    }

    private String approved(String sql, Object... params) {
        return platform.sql(sql).params(params).query(String.class).single();
    }

    @Test
    void descriptionsAndTermsAreImportedIdempotentlyAndExported() {
        String termKey = unique("site");
        assertThat(post(admin, "/api/glossary/terms", Map.of("key", termKey, "name", "Site " + termKey,
                "definition", "A place that stores stock"))).hasStatus(201);
        byte[] file = workbook(
                List.of(row("test", "inventory", "warehouse", "TABLE", "  Where   stock is kept ", null, termKey),
                        row("test", "inventory", "transfer", "TABLE", null, null, null),
                        row("test", "inventory", "no_such_table", "TABLE", "x", null, null),
                        row("nope", "inventory", "warehouse", "TABLE", "x", null, null)),
                List.of(row("test", "inventory", "warehouse", "name", "text", "Warehouse name", null, termKey),
                        row("test", "inventory", "warehouse", "no_such_column", "text", "x", null, null),
                        row("test", "inventory", "transfer", "quantity", "integer", "x".repeat(501), null, null)));

        JsonNode plan = body(upload(mvc, admin, IMPORT, "", "catalog.xlsx", file), 200);
        assertThat(plan.get("mode").asString()).isEqualTo("DRY_RUN");
        assertThat(plan.get("plan")).extracting(r -> r.get("action").asString())
                .containsExactly("UPDATE", "UNCHANGED", "ERROR", "ERROR", "UPDATE", "ERROR", "ERROR");
        assertThat(plan.get("plan").get(0).get("changes")).extracting(JsonNode::asString)
                .containsExactly("description", "terms");
        assertThat(plan.get("plan").get(6).get("reason").asString()).contains("longer than 500");
        assertThat(approved("select ai_status from bi_table where id = ?", tableId("inventory", "warehouse")))
                .isEqualTo("NONE");

        JsonNode applied = body(upload(mvc, admin, IMPORT, "mode=APPLY&skipErrors=true", "catalog.xlsx", file),
                200);
        assertThat(applied.get("applied").asBoolean()).isTrue();
        long warehouse = tableId("inventory", "warehouse");
        assertThat(approved("select ai_description from bi_table where id = ? and ai_status = 'APPROVED'",
                warehouse)).isEqualTo("Where stock is kept");
        assertThat(approved("select ai_description from bi_column where table_id = ? and name = 'name' "
                + "and ai_status = 'APPROVED'", warehouse)).isEqualTo("Warehouse name");
        assertThat(platform.sql("select count(*) from glossary_term_mapping m join glossary_term t on t.id = m.term_id "
                + "where t.key = ?").param(termKey).query(Long.class).single()).isEqualTo(2);
        assertThat(platform.sql("select count(*) from bi_table where name = 'no_such_table'").query(Long.class)
                .single()).isZero();

        JsonNode again = body(upload(mvc, admin, IMPORT, "mode=APPLY&skipErrors=true", "catalog.xlsx", file), 200);
        assertThat(again.get("counts").get("update").asInt()).isZero();
        assertThat(again.get("counts").get("unchanged").asInt()).isEqualTo(3);

        Map<String, Table> exported = TabularReader.xlsx(download(mvc, admin,
                "/api/metadata/catalog/export?connection=test&schema=inventory"), 100_000);
        Table.Row table = exported.get("tables").rows().stream().filter(r -> "warehouse".equals(r.get("table")))
                .findFirst().orElseThrow();
        assertThat(table.get("description")).isEqualTo("Where stock is kept");
        assertThat(table.get("terms")).isEqualTo(termKey);
        assertThat(exported.get("tables").rows()).extracting(r -> r.get("schema")).containsOnly("inventory");
        assertThat(exported.get("columns").rows()).anySatisfy(r -> {
            assertThat(r.get("table")).isEqualTo("warehouse");
            assertThat(r.get("column")).isEqualTo("name");
            assertThat(r.get("description")).isEqualTo("Warehouse name");
        });
        // The whole connection when no schema is given; a suggested (unreviewed) description is not exported.
        Map<String, Table> all = TabularReader.xlsx(download(mvc, admin,
                "/api/metadata/catalog/export?connection=test"), 100_000);
        assertThat(all.get("tables").rows()).extracting(r -> r.get("schema")).contains("sales", "inventory", "hr");
    }

    @Test
    void exportNeedsAKnownConnectionAndImportNeedsAStewardAndASheet() {
        MockHttpSession analyst = member(null, "ANALYST");
        assertThat(mvc.get().uri("/api/metadata/catalog/export?connection=test").session(analyst).exchange())
                .hasStatusOk();
        assertThat(get(admin, "/api/metadata/catalog/export?connection=nope")).hasStatus(404);
        assertThat(get(admin, "/api/metadata/catalog/export")).hasStatus(400);
        byte[] file = workbook(List.of(), List.of());
        assertThat(upload(mvc, analyst, IMPORT, "", "c.xlsx", file)).hasStatus(403);
        byte[] other = TabularWriter.xlsx(List.of(new SheetData("Other", List.of("a"), List.of())));
        assertThat(detail(upload(mvc, admin, IMPORT, "", "c.xlsx", other), 400)).contains("neither");
        byte[] missing = TabularWriter.xlsx(List.of(new SheetData("Tables", List.of("schema"), List.of())));
        assertThat(detail(upload(mvc, admin, IMPORT, "", "c.xlsx", missing), 400)).contains("connection");
        MockHttpSession steward = member(null, "DATA_STEWARD");
        assertThat(upload(mvc, steward, IMPORT, "", "c.xlsx", file)).hasStatusOk();
    }
}
