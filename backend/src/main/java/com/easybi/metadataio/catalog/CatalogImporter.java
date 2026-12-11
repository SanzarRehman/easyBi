package com.easybi.metadataio.catalog;

import com.easybi.ai.describe.DescriptionApi.ColumnReview;
import com.easybi.ai.describe.DescriptionApi.ReviewRequest;
import com.easybi.ai.describe.DescriptionApi.ReviewStatus;
import com.easybi.ai.describe.DescriptionService;
import com.easybi.common.ApiException;
import com.easybi.glossary.GlossaryApi.MappingRequest;
import com.easybi.glossary.GlossaryApi.TargetType;
import com.easybi.glossary.MappingService;
import com.easybi.identity.AppUser;
import com.easybi.metadataio.CatalogRefs;
import com.easybi.metadataio.CatalogRefs.TableRef;
import com.easybi.metadataio.ContentKeys;
import com.easybi.metadataio.ContentKeys.Kind;
import com.easybi.metadataio.ImportRun;
import com.easybi.metadataio.ImportRun.Outcome;
import com.easybi.metadataio.io.Table;
import com.easybi.metadataio.io.Table.Row;
import com.easybi.metadataio.io.TabularReader;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * Imports catalog annotations: business descriptions (saved as reviewed, APPROVED descriptions, as a data
 * administrator's edit in the app would be) and glossary term mappings of tables and columns. Annotations only:
 * tables and columns are matched by connection, schema and name, and one that is not in the catalog is reported as
 * an error, never created. A blank description changes nothing, and mappings are only ever added.
 */
@Service
public class CatalogImporter {

    static final int MAX_TABLE_TEXT = 1000;
    static final int MAX_COLUMN_TEXT = 500;

    private final CatalogRefs catalog;
    private final ContentKeys keys;
    private final DescriptionService descriptions;
    private final MappingService mappings;
    private final JdbcClient jdbc;

    public CatalogImporter(CatalogRefs catalog, ContentKeys keys, DescriptionService descriptions,
                           MappingService mappings, JdbcClient jdbc) {
        this.catalog = catalog;
        this.keys = keys;
        this.descriptions = descriptions;
        this.mappings = mappings;
        this.jdbc = jdbc;
    }

    /** Reads the Tables and Columns sheets (either may be missing) and carries out their rows. */
    public void run(ImportRun run, AppUser user, byte[] bytes, int maxRows) {
        Map<String, Table> sheets = TabularReader.xlsx(bytes, maxRows);
        Table tables = sheets.get(CatalogExporter.TABLES.toLowerCase(Locale.ROOT));
        Table columns = sheets.get(CatalogExporter.COLUMNS.toLowerCase(Locale.ROOT));
        if (tables == null && columns == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "The workbook has neither a Tables nor a Columns sheet");
        }
        if (tables != null) {
            TabularReader.require(tables, "connection", "schema", "table");
            for (Row r : tables.rows()) {
                run.step(tables.name(), r.number(), "TABLE", ref(r, false), () -> table(user, r));
            }
        }
        if (columns != null) {
            TabularReader.require(columns, "connection", "schema", "table", "column");
            for (Row r : columns.rows()) {
                run.step(columns.name(), r.number(), "COLUMN", ref(r, true), () -> column(user, r));
            }
        }
    }

    private Outcome table(AppUser user, Row r) {
        TableRef table = catalog.requireTable(r.get("connection"), r.get("schema"), r.get("table"));
        List<String> changes = new ArrayList<>();
        String wanted = text(r.get("description"), MAX_TABLE_TEXT, "table description");
        if (wanted != null) {
            String current = jdbc.sql("""
                            select case when ai_status = 'APPROVED' then ai_description end from bi_table
                            where id = ?""")
                    .param(table.id()).query(String.class).optional().orElse(null);
            if (!wanted.equals(current)) {
                descriptions.review(user, table.id(), new ReviewRequest(ReviewStatus.APPROVED, wanted, List.of()));
                changes.add("description");
            }
        }
        if (addTerms(user, r.get("terms"), TargetType.TABLE, table.id(), table.canonicalId())) {
            changes.add("terms");
        }
        return Outcome.of(false, changes);
    }

    private Outcome column(AppUser user, Row r) {
        TableRef table = catalog.requireTable(r.get("connection"), r.get("schema"), r.get("table"));
        String name = r.get("column");
        long columnId = catalog.requireColumn(table, name);
        List<String> changes = new ArrayList<>();
        String wanted = text(r.get("description"), MAX_COLUMN_TEXT, "column description");
        if (wanted != null) {
            String current = jdbc.sql("""
                            select case when ai_status = 'APPROVED' then ai_description end from bi_column
                            where id = ?""")
                    .param(columnId).query(String.class).optional().orElse(null);
            if (!wanted.equals(current)) {
                descriptions.review(user, table.id(), new ReviewRequest(null, null,
                        List.of(new ColumnReview(name, ReviewStatus.APPROVED, wanted))));
                changes.add("description");
            }
        }
        if (addTerms(user, r.get("terms"), TargetType.COLUMN, columnId, table.canonicalId() + "/" + name)) {
            changes.add("terms");
        }
        return Outcome.of(false, changes);
    }

    /** Maps the listed terms (by key) to the object when they are not mapped yet; true when one was added. */
    private boolean addTerms(AppUser user, String cell, TargetType type, long targetId, String canonicalId) {
        boolean added = false;
        for (String termKey : split(cell)) {
            long termId = keys.require(Kind.TERM, termKey);
            boolean mapped = jdbc.sql("""
                            select exists (select 1 from glossary_term_mapping
                                           where term_id = ? and target_type = ? and target_key = ?)""")
                    .params(termId, type.name(), canonicalId).query(Boolean.class).single();
            if (!mapped) {
                mappings.add(user, termId, new MappingRequest(type, targetId, null));
                added = true;
            }
        }
        return added;
    }

    /** Whitespace collapsed as the description service stores it; null when blank; 400 when too long. */
    static String text(String value, int max, String what) {
        if (value == null) {
            return null;
        }
        String clean = value.replaceAll("\\p{Cntrl}", " ").replaceAll("\\s+", " ").trim();
        if (clean.isEmpty()) {
            return null;
        }
        if (clean.length() > max) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "The " + what + " is longer than " + max + " characters");
        }
        return clean;
    }

    static List<String> split(String value) {
        if (value == null) {
            return List.of();
        }
        Set<String> parts = new LinkedHashSet<>();
        Arrays.stream(value.split("\\|")).map(String::strip).filter(s -> !s.isEmpty()).forEach(parts::add);
        return List.copyOf(parts);
    }

    private static String ref(Row r, boolean column) {
        String table = Objects.toString(r.get("connection"), "?") + "/" + Objects.toString(r.get("schema"), "?") + "."
                + Objects.toString(r.get("table"), "?");
        return column ? table + "." + Objects.toString(r.get("column"), "?") : table;
    }
}
