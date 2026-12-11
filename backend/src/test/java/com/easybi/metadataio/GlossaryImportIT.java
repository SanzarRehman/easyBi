package com.easybi.metadataio;

import static com.easybi.metadataio.MetadataHttp.csv;
import static com.easybi.metadataio.MetadataHttp.download;
import static com.easybi.metadataio.MetadataHttp.row;
import static com.easybi.metadataio.MetadataHttp.text;
import static com.easybi.metadataio.MetadataHttp.upload;
import static org.assertj.core.api.Assertions.assertThat;

import com.easybi.SemanticTestSupport;
import com.easybi.TestcontainersConfiguration;
import com.easybi.metadataio.io.Table;
import com.easybi.metadataio.io.TabularReader;
import com.easybi.metadataio.io.TabularWriter;
import com.easybi.metadataio.io.TabularWriter.SheetData;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;
import tools.jackson.databind.JsonNode;

/** Glossary export and import: formats, dry run and apply, idempotency, approval, conflicts, roles, history. */
class GlossaryImportIT extends SemanticTestSupport {

    private static final String IMPORT = "/api/metadata/glossary/import";
    private static final List<String> CSV_COLUMNS = List.of("record", "key", "name", "description", "definition",
            "parent_key", "domain_key", "owner", "certified", "synonyms", "status", "term_key", "target_type",
            "connection", "schema", "table", "column", "dataset", "field");

    private static List<String> domain(String key, String name, String parent) {
        return row("DOMAIN", key, name, "About " + name, null, parent, null, TestcontainersConfiguration.ADMIN_USERNAME,
                null, null, null, null, null, null, null, null, null, null, null);
    }

    private static List<String> term(String key, String name, String definition, String domain, String synonyms) {
        return row("TERM", key, name, null, definition, null, domain, null, "false", synonyms, null, null, null,
                null, null, null, null, null, null);
    }

    private static List<String> mapping(String term, String type, String schema, String table, String column) {
        return row("MAPPING", null, null, null, null, null, null, null, null, null, null, term, type, "test",
                schema, table, column, null, null);
    }

    /** Other glossary tests count the terms on sales tables, so this class leaves no catalog mappings behind. */
    @AfterEach
    void removeCatalogMappings() {
        platform.sql("""
                delete from glossary_term_mapping where target_type in ('TABLE', 'COLUMN') and term_id in
                  (select id from glossary_term where key like 'net\\_revenue\\_%' or key like 'margin\\_%')""")
                .update();
    }

    private JsonNode importCsv(MockHttpSession session, String query, List<List<String>> rows, int status) {
        return body(upload(mvc, session, IMPORT, query, "glossary.csv", csv(CSV_COLUMNS, rows)), status);
    }

    private JsonNode term(String key) {
        long id = platform.sql("select id from glossary_term where key = ?").param(key).query(Long.class).single();
        return body(get(admin, "/api/glossary/terms/" + id), 200);
    }

    private long count(String sql, Object... params) {
        return platform.sql(sql).params(params).query(Long.class).single();
    }

    @Test
    void csvImportIsPlannedByDryRunAppliedOnceAndIdempotent() {
        String parent = unique("fin");
        String child = unique("rev");
        String termKey = unique("net_revenue");
        List<List<String>> rows = List.of(
                domain(child, "Revenue " + child, parent), // child first: parents are handled first anyway
                domain(parent, "Finance " + parent, null),
                term(termKey, "Net revenue " + termKey, "Revenue after returns", child, "turnover|net sales"),
                mapping(termKey, "TABLE", "sales", "sales_order", null),
                mapping(termKey, "COLUMN", "sales", "sales_order", "total_amount"));

        JsonNode plan = importCsv(admin, "mode=DRY_RUN", rows, 200);
        assertThat(plan.get("status").asString()).isEqualTo("SUCCEEDED");
        assertThat(plan.get("applied").asBoolean()).isFalse();
        assertThat(plan.get("format").asString()).isEqualTo("CSV");
        assertThat(plan.get("counts").get("create").asInt()).isEqualTo(5);
        assertThat(plan.get("plan")).extracting(r -> r.get("objectType").asString())
                .containsExactly("DOMAIN", "DOMAIN", "TERM", "MAPPING", "MAPPING");
        assertThat(plan.get("plan").get(0).get("ref").asString()).isEqualTo(parent);
        assertThat(count("select count(*) from glossary_domain where key in (?, ?)", parent, child)).isZero();
        assertThat(count("select count(*) from glossary_term where key = ?", termKey)).isZero();
        assertThat(countAudit("METADATA_IMPORT", plan.get("id").asLong())).isEqualTo(1);
        assertThat(count("select count(*) from audit_event where action = 'GLOSSARY_TERM_CREATED' "
                + "and details::text like ?", "%" + termKey + "%")).isZero();

        JsonNode applied = importCsv(admin, "mode=APPLY", rows, 200);
        assertThat(applied.get("applied").asBoolean()).isTrue();
        assertThat(applied.get("counts").get("create").asInt()).isEqualTo(5);
        JsonNode created = term(termKey);
        assertThat(created.get("status").asString()).isEqualTo("DRAFT");
        assertThat(created.get("domain").get("key").asString()).isEqualTo(child);
        assertThat(created.get("synonyms")).extracting(s -> s.get("synonym").asString())
                .containsExactlyInAnyOrder("turnover", "net sales");
        assertThat(created.get("mappings")).hasSize(2);
        assertThat(count("select count(*) from glossary_domain c join glossary_domain p on p.id = c.parent_id "
                + "where c.key = ? and p.key = ?", child, parent)).isEqualTo(1);

        JsonNode again = importCsv(admin, "mode=APPLY", rows, 200);
        assertThat(again.get("counts").get("unchanged").asInt()).isEqualTo(5);
        assertThat(again.get("counts").get("create").asInt()).isZero();
        assertThat(term(termKey).get("version").asInt()).isEqualTo(created.get("version").asInt());

        // The history lists the jobs, newest first, and keeps the plan.
        JsonNode history = body(get(admin, "/api/metadata/imports?artifact=GLOSSARY&size=3"), 200);
        assertThat(history.get("items").get(0).get("id").asLong()).isEqualTo(again.get("id").asLong());
        assertThat(history.get("items").get(0).has("plan")).isFalse();
        JsonNode detail = body(get(admin, "/api/metadata/imports/" + plan.get("id").asLong()), 200);
        assertThat(detail.get("mode").asString()).isEqualTo("DRY_RUN");
        assertThat(detail.get("plan")).hasSize(5);
        assertThat(detail.get("fileName").asString()).isEqualTo("glossary.csv");
        assertThat(detail.get("fileSha256").asString()).hasSize(64);
        assertThat(get(admin, "/api/metadata/imports/99999999")).hasStatus(404);
        JsonNode limits = body(get(admin, "/api/metadata/imports/limits"), 200);
        assertThat(limits.get("maxImportMb").asInt()).isEqualTo(20);
        assertThat(limits.get("maxImportRows").asInt()).isPositive();
        assertThat(limits.get("maxExportRows").asInt()).isPositive();
    }

    @Test
    void xlsxExportReimportsAndAsApprovedApprovesNewTermsAndRevisions() {
        String key = unique("margin");
        long id = id(post(admin, "/api/glossary/terms", Map.of("key", key, "name", "Margin " + key,
                "definition", "Revenue minus cost", "synonyms", List.of("gross margin"))), 201);
        assertThat(post(admin, "/api/glossary/terms/" + id + "/mappings", Map.of("targetType", "TABLE",
                "targetId", tableId("sales", "order_line")))).hasStatusOk();
        long dataset = createDataset(admin, ordersDataset("LEFT"));
        String datasetKey = platform.sql("select key from bi_dataset where id = ?").param(dataset)
                .query(String.class).single();
        assertThat(post(admin, "/api/glossary/terms/" + id + "/mappings", Map.of("targetType", "DATASET_FIELD",
                "targetId", dataset, "field", "total_amount"))).hasStatusOk();

        byte[] file = download(mvc, admin, "/api/metadata/glossary/export?format=xlsx");
        Map<String, Table> sheets = TabularReader.xlsx(file, 100_000);
        assertThat(sheets).containsKeys("domains", "terms", "mappings");
        Table.Row exported = sheets.get("terms").rows().stream().filter(r -> key.equals(r.get("key"))).findFirst()
                .orElseThrow();
        assertThat(exported.get("synonyms")).isEqualTo("gross margin");
        assertThat(exported.get("status")).isEqualTo("DRAFT");
        assertThat(sheets.get("mappings").rows()).anySatisfy(r -> {
            assertThat(r.get("term_key")).isEqualTo(key);
            assertThat(r.get("connection")).isEqualTo("test");
            assertThat(r.get("table")).isEqualTo("order_line");
        });
        assertThat(sheets.get("mappings").rows()).anySatisfy(r -> {
            assertThat(r.get("dataset")).isEqualTo(datasetKey);
            assertThat(r.get("field")).isEqualTo("total_amount");
        });
        assertThat(text(download(mvc, admin, "/api/metadata/glossary/export?format=csv")))
                .startsWith("record,key,name").contains("TERM," + key + ",Margin " + key);
        assertThat(count("select count(*) from audit_event where action = 'METADATA_EXPORT'")).isPositive();

        // Re-importing the export as is changes nothing.
        JsonNode same = body(upload(mvc, admin, IMPORT, "mode=DRY_RUN", "export.xlsx", file), 200);
        assertThat(same.get("plan")).filteredOn(r -> key.equals(r.get("ref").asString()))
                .extracting(r -> r.get("action").asString()).containsExactly("UNCHANGED");
        assertThat(same.get("counts").get("error").asInt()).isZero();

        // New term approved on import; the existing one gets a changed definition and is approved too.
        String fresh = unique("churn");
        byte[] edited = TabularWriter.xlsx(List.of(new SheetData("Terms", List.of("key", "name", "definition",
                "domain_key", "owner", "certified", "synonyms", "status"), List.of(
                row(fresh, "Churn " + fresh, "Customers lost", null, null, "no", null, "APPROVED"),
                row(key, "Margin " + key, "Revenue minus cost of goods", null, null, "no", "gross margin|GM",
                        null)))));
        JsonNode result = body(upload(mvc, admin, IMPORT, "mode=APPLY&asApproved=true", "terms.xlsx", edited), 200);
        assertThat(result.get("applied").asBoolean()).isTrue();
        assertThat(result.get("plan").get(0).get("action").asString()).isEqualTo("CREATE");
        assertThat(result.get("plan").get(0).get("reason").asString()).isEqualTo("Approved on import");
        assertThat(result.get("plan").get(1).get("changes")).extracting(JsonNode::asString)
                .contains("definition", "status", "synonyms");
        assertThat(term(fresh).get("status").asString()).isEqualTo("APPROVED");
        JsonNode updated = term(key);
        assertThat(updated.get("status").asString()).isEqualTo("APPROVED");
        assertThat(updated.get("definition").asString()).isEqualTo("Revenue minus cost of goods");
        assertThat(updated.get("synonyms")).hasSize(2);
    }

    @Test
    void conflictsAndErrorsBlockApplyUnlessSkipped() {
        String deprecated = unique("old");
        long id = id(post(admin, "/api/glossary/terms", Map.of("key", deprecated, "name", "Old " + deprecated,
                "definition", "Retired")), 201);
        assertThat(post(admin, "/api/glossary/terms/" + id + "/submit", Map.of())).hasStatusOk();
        assertThat(post(admin, "/api/glossary/terms/" + id + "/approve", Map.of())).hasStatusOk();
        assertThat(post(admin, "/api/glossary/terms/" + id + "/deprecate", Map.of("comment", "gone")))
                .hasStatusOk();
        String fresh = unique("fresh");
        List<List<String>> rows = List.of(
                term(fresh, "Fresh " + fresh, "New", null, null),
                term(deprecated, "Old " + deprecated, "Changed", null, null),
                mapping(fresh, "TABLE", "sales", "no_such_table", null),
                mapping(fresh, "COLUMN", "sales", "sales_order", "no_such_column"),
                row("MAPPING", null, null, null, null, null, null, null, null, null, null, null, "TABLE", "test",
                        "sales", "customer", null, null, null),
                term("Bad Key", "Bad", "x", null, null),
                term(unique("x"), "Orphan", "x", "no_such_domain", null));

        JsonNode failed = importCsv(admin, "mode=APPLY", rows, 200);
        assertThat(failed.get("status").asString()).isEqualTo("FAILED");
        assertThat(failed.get("applied").asBoolean()).isFalse();
        assertThat(failed.get("error").asString()).contains("nothing was changed");
        assertThat(failed.get("counts").get("conflict").asInt()).isEqualTo(1);
        assertThat(failed.get("counts").get("error").asInt()).isEqualTo(5);
        // The plan is in the order rows are carried out: terms before mappings, each with its file row.
        assertThat(failed.get("plan")).extracting(r -> r.get("row").asInt()).containsExactly(1, 2, 6, 7, 3, 4, 5);
        assertThat(failed.get("plan").get(1).get("reason").asString()).contains("deprecated");
        assertThat(failed.get("plan").get(4).get("reason").asString()).contains("not in the catalog");
        assertThat(count("select count(*) from glossary_term where key = ?", fresh)).isZero();

        JsonNode skipped = importCsv(admin, "mode=APPLY&skipErrors=true", rows, 200);
        assertThat(skipped.get("status").asString()).isEqualTo("SUCCEEDED");
        assertThat(skipped.get("applied").asBoolean()).isTrue();
        assertThat(count("select count(*) from glossary_term where key = ?", fresh)).isEqualTo(1);
        assertThat(term(deprecated).get("definition").asString()).isEqualTo("Retired");
    }

    @Test
    void rolesFileProblemsAndHistoryOwnership() {
        MockHttpSession analyst = member(null, "ANALYST");
        MockHttpSession viewer = member(null, "VIEWER");
        MockHttpSession steward = member(null, "DATA_STEWARD");
        byte[] empty = csv(CSV_COLUMNS, List.of());

        assertThat(mvc.get().uri("/api/metadata/glossary/export?format=csv").session(analyst).exchange())
                .hasStatusOk();
        assertThat(mvc.get().uri("/api/metadata/glossary/export").session(viewer).exchange()).hasStatus(403);
        assertThat(upload(mvc, analyst, IMPORT, "", "g.csv", empty)).hasStatus(403);
        assertThat(mvc.get().uri("/api/metadata/imports").session(analyst).exchange()).hasStatus(403);
        assertThat(get(admin, "/api/metadata/glossary/export?format=pdf")).hasStatus(400);

        assertThat(detail(upload(mvc, steward, IMPORT, "", "g.xlsx", "not a workbook".getBytes()), 400))
                .contains("not a valid .xlsx");
        assertThat(detail(upload(mvc, steward, IMPORT, "", "g.txt", empty), 400)).contains(".xlsx or .csv");
        assertThat(detail(upload(mvc, steward, IMPORT, "format=csv", "g.txt",
                csv(List.of("key"), List.of(row("a")))), 400)).contains("record");
        assertThat(detail(upload(mvc, steward, IMPORT, "format=csv", "g.csv",
                csv(List.of("record", "key"), List.of(row("THING", "a")))), 400))
                .contains("record must be DOMAIN, TERM or MAPPING");
        assertThat(detail(upload(mvc, steward, IMPORT, "", "g.csv", new byte[0]), 400)).contains("Choose a file");
        JsonNode ok = body(upload(mvc, steward, IMPORT, "", "g.csv", empty), 200);
        assertThat(ok.get("counts").get("total").asInt()).isZero();

        JsonNode mine = body(mvc.get().uri("/api/metadata/imports?size=100").session(steward).exchange(), 200);
        assertThat(mine.get("items")).extracting(j -> j.get("username").asString()).containsOnly(
                platform.sql("select username from app_user where id = ?").param(userId(steward))
                        .query(String.class).single());
        assertThat(mine.get("items")).extracting(j -> j.get("status").asString()).contains("FAILED", "SUCCEEDED");
        assertThat(mine.get("total").asInt()).isEqualTo(4); // an empty upload is refused before it is a job

        long adminJob = importCsv(admin, "", List.of(), 200).get("id").asLong();
        assertThat(mvc.get().uri("/api/metadata/imports/" + adminJob).session(steward).exchange()).hasStatus(404);
        assertThat(mvc.get().uri("/api/metadata/imports/" + ok.get("id").asLong()).session(steward).exchange())
                .hasStatusOk();
        assertThat(get(admin, "/api/metadata/imports/" + ok.get("id").asLong())).hasStatusOk();
        assertThat(get(admin, "/api/metadata/imports?size=500")).hasStatus(400);
    }

    @Test
    void formulaLikeCellsAreEscapedOnExportAndUnescapedOnImport() {
        String key = unique("formula");
        List<List<String>> rows = new ArrayList<>();
        rows.add(term(key, "=SUM(A1) " + key, "+cmd|' /C calc'!A0", null, "@risk"));
        JsonNode applied = importCsv(admin, "mode=APPLY", rows, 200);
        assertThat(applied.get("applied").asBoolean()).isTrue();
        assertThat(term(key).get("name").asString()).startsWith("=SUM(A1)");
        String exported = text(download(mvc, admin, "/api/metadata/glossary/export?format=csv"));
        assertThat(exported).contains("'=SUM(A1) " + key).contains("'+cmd");
        // Re-importing the escaped file gives the original text back.
        JsonNode again = body(upload(mvc, admin, IMPORT, "mode=DRY_RUN", "g.csv", exported.getBytes()), 200);
        assertThat(again.get("plan")).filteredOn(r -> key.equals(r.get("ref").asString()))
                .extracting(r -> r.get("action").asString()).containsExactly("UNCHANGED");
    }
}
