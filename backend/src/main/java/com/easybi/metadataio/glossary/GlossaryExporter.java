package com.easybi.metadataio.glossary;

import com.easybi.identity.AppUser;
import com.easybi.identity.Role;
import com.easybi.metadataio.ExportFile;
import com.easybi.metadataio.ImportApi.Format;
import com.easybi.metadataio.io.TabularWriter;
import com.easybi.metadataio.io.TabularWriter.SheetData;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * Exports the business glossary: domains (parents before children), terms with synonyms, and mappings by stable
 * reference. Terms carry their live text (a pending revision is not exported). Mappings to datasets the caller
 * cannot read are left out.
 */
@Service
public class GlossaryExporter {

    /** The glossary as rows, one list per record type, in the columns of {@link GlossaryFormat}. */
    public record Rows(List<List<String>> domains, List<List<String>> terms, List<List<String>> mappings) {
        int size() {
            return domains.size() + terms.size() + mappings.size();
        }
    }

    private final JdbcClient jdbc;

    public GlossaryExporter(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public ExportFile export(AppUser user, Format format, int maxRows) {
        Rows rows = rows(user);
        ExportFile.checkSize(rows.size(), maxRows);
        Map<String, Integer> counts = new LinkedHashMap<>();
        counts.put("domains", rows.domains().size());
        counts.put("terms", rows.terms().size());
        counts.put("mappings", rows.mappings().size());
        if (format == Format.CSV) {
            return new ExportFile("easybi-glossary.csv", ExportFile.CSV, TabularWriter.csv(GlossaryFormat.CSV_COLUMNS,
                    csvRows(rows)), counts);
        }
        return new ExportFile("easybi-glossary.xlsx", ExportFile.XLSX, TabularWriter.xlsx(List.of(
                new SheetData(GlossaryFormat.DOMAINS, GlossaryFormat.DOMAIN_COLUMNS, rows.domains()),
                new SheetData(GlossaryFormat.TERMS, GlossaryFormat.TERM_COLUMNS, rows.terms()),
                new SheetData(GlossaryFormat.MAPPINGS, GlossaryFormat.MAPPING_COLUMNS, rows.mappings()))), counts);
    }

    public Rows rows(AppUser user) {
        List<List<String>> domains = jdbc.sql("""
                        with recursive tree(id, depth) as (
                            select id, 0 from glossary_domain where parent_id is null
                            union all
                            select d.id, t.depth + 1 from glossary_domain d join tree t on d.parent_id = t.id)
                        select d.key, d.name, d.description, p.key as parent_key, u.username
                        from glossary_domain d join tree on tree.id = d.id
                        left join glossary_domain p on p.id = d.parent_id
                        left join app_user u on u.id = d.owner_id
                        order by tree.depth, d.key""")
                .query((rs, i) -> cells(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getString(5)))
                .list();
        List<List<String>> terms = jdbc.sql("""
                        select t.key, t.name, t.definition, d.key as domain_key, u.username, t.certified,
                               (select string_agg(s.synonym, '|' order by s.id) from glossary_synonym s
                                where s.term_id = t.id) as synonyms, t.status
                        from glossary_term t
                        left join glossary_domain d on d.id = t.domain_id
                        left join app_user u on u.id = t.owner_id
                        order by t.key""")
                .query((rs, i) -> cells(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getString(5), rs.getBoolean(6) ? "TRUE" : "FALSE", rs.getString(7), rs.getString(8)))
                .list();
        List<List<String>> mappings = jdbc.sql("""
                        select t.key, m.target_type, m.canonical_id, ds.key as dataset_key, m.field_name
                        from glossary_term_mapping m
                        join glossary_term t on t.id = m.term_id
                        left join bi_dataset ds on ds.id = m.dataset_id
                        where m.dataset_id is null or cast(:everything as boolean) or exists (
                            select 1 from workspace_member wm
                            join workspace w on w.id = wm.workspace_id and w.archived_at is null
                            where wm.workspace_id = ds.workspace_id and wm.user_id = :userId
                              and (wm.role in ('ADMIN', 'CONTRIBUTOR') or ds.status = 'PUBLISHED'))
                        order by t.key, m.target_type, m.target_key""")
                .param("everything", user.hasRole(Role.PLATFORM_ADMIN)).param("userId", user.id())
                .query((rs, i) -> mapping(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getString(5)))
                .list();
        return new Rows(domains, terms, mappings);
    }

    /** A mapping row: catalog targets split from their canonical id (source/schema/table[/column]). */
    static List<String> mapping(String term, String type, String canonicalId, String datasetKey, String field) {
        if (canonicalId == null) {
            return cells(term, type, null, null, null, null, datasetKey, field);
        }
        String[] parts = canonicalId.split("/", 4);
        return cells(term, type, parts[0], unescape(parts[1]), parts.length > 2 ? unescape(parts[2]) : null,
                parts.length > 3 ? parts[3] : null, null, null);
    }

    /** Catalog names in canonical ids escape '/' as %2F and '%' as %25. */
    static String unescape(String name) {
        return URLDecoder.decode(name.replace("+", "%2B"), StandardCharsets.UTF_8);
    }

    private static List<List<String>> csvRows(Rows rows) {
        List<List<String>> out = new ArrayList<>();
        for (List<String> d : rows.domains()) {
            out.add(cells("DOMAIN", d.get(0), d.get(1), d.get(2), null, d.get(3), null, d.get(4), null, null, null,
                    null, null, null, null, null, null, null, null));
        }
        for (List<String> t : rows.terms()) {
            out.add(cells("TERM", t.get(0), t.get(1), null, t.get(2), null, t.get(3), t.get(4), t.get(5), t.get(6),
                    t.get(7), null, null, null, null, null, null, null, null));
        }
        for (List<String> m : rows.mappings()) {
            out.add(cells("MAPPING", null, null, null, null, null, null, null, null, null, null, m.get(0), m.get(1),
                    m.get(2), m.get(3), m.get(4), m.get(5), m.get(6), m.get(7)));
        }
        return out;
    }

    static List<String> cells(String... values) {
        return new ArrayList<>(Arrays.asList(values));
    }
}
