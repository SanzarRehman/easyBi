package com.easybi.metadataio.catalog;

import com.easybi.common.ApiException;
import com.easybi.metadataio.CatalogRefs;
import com.easybi.metadataio.ExportFile;
import com.easybi.metadataio.io.TabularWriter;
import com.easybi.metadataio.io.TabularWriter.SheetData;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * Exports catalog annotations of one connection (optionally one schema) as XLSX: the reviewed business description
 * and the glossary terms mapped to every table and column still in the source. Structure columns (object type, data
 * type, the source's own comment) are there to read, an import ignores them. EasyBi has no catalog tags yet, so
 * there are none to export.
 */
@Service
public class CatalogExporter {

    static final String TABLES = "Tables";
    static final String COLUMNS = "Columns";
    static final List<String> TABLE_COLUMNS = List.of("connection", "schema", "table", "object_type", "description",
            "source_comment", "terms");
    static final List<String> COLUMN_COLUMNS = List.of("connection", "schema", "table", "column", "data_type",
            "description", "source_comment", "terms");

    private final JdbcClient jdbc;
    private final CatalogRefs refs;

    public CatalogExporter(JdbcClient jdbc, CatalogRefs refs) {
        this.jdbc = jdbc;
        this.refs = refs;
    }

    public ExportFile export(String connection, String schema, int maxRows) {
        if (connection == null || connection.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Choose the connection to export (connection=<key>)");
        }
        refs.connection(connection).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND,
                "No connection with the key '" + connection + "'"));
        String schemaFilter = schema == null || schema.isBlank() ? null : schema.trim();
        long columnCount = jdbc.sql("""
                        select count(*) from bi_column c join bi_table t on t.id = c.table_id
                        join bi_schema s on s.id = t.schema_id
                        where s.source_id = :connection and (cast(:schema as text) is null or s.name = :schema)
                          and t.status = 'ACTIVE'""")
                .param("connection", connection).param("schema", schemaFilter).query(Long.class).single();
        ExportFile.checkSize((int) Math.min(Integer.MAX_VALUE, columnCount), maxRows);
        List<List<String>> tables = jdbc.sql("""
                        select s.source_id, s.name as schema_name, t.name, t.object_type,
                               case when t.ai_status = 'APPROVED' then t.ai_description end as description,
                               t.db_comment,
                               (select string_agg(g.key, '|' order by g.key) from glossary_term_mapping m
                                join glossary_term g on g.id = m.term_id
                                where m.target_type = 'TABLE' and m.target_key = t.canonical_id) as terms
                        from bi_table t join bi_schema s on s.id = t.schema_id
                        where s.source_id = :connection and (cast(:schema as text) is null or s.name = :schema)
                          and t.status = 'ACTIVE'
                        order by s.name, t.name""")
                .param("connection", connection).param("schema", schemaFilter)
                .query((rs, i) -> cells(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getString(5), rs.getString(6), rs.getString(7)))
                .list();
        ExportFile.checkSize((int) columnCount + tables.size(), maxRows);
        List<List<String>> columns = jdbc.sql("""
                        select s.source_id, s.name as schema_name, t.name as table_name, c.name, c.data_type,
                               case when c.ai_status = 'APPROVED' then c.ai_description end as description,
                               c.db_comment,
                               (select string_agg(g.key, '|' order by g.key) from glossary_term_mapping m
                                join glossary_term g on g.id = m.term_id
                                where m.target_type = 'COLUMN' and m.target_key = c.canonical_id) as terms
                        from bi_column c join bi_table t on t.id = c.table_id
                        join bi_schema s on s.id = t.schema_id
                        where s.source_id = :connection and (cast(:schema as text) is null or s.name = :schema)
                          and t.status = 'ACTIVE'
                        order by s.name, t.name, c.ordinal""")
                .param("connection", connection).param("schema", schemaFilter)
                .query((rs, i) -> cells(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getString(5), rs.getString(6), rs.getString(7), rs.getString(8)))
                .list();
        Map<String, Integer> counts = new LinkedHashMap<>();
        counts.put("tables", tables.size());
        counts.put("columns", columns.size());
        String name = "easybi-catalog-" + connection + (schemaFilter == null ? "" : "-" + schemaFilter
                .replaceAll("[^A-Za-z0-9_.-]", "_")) + ".xlsx";
        return new ExportFile(name, ExportFile.XLSX, TabularWriter.xlsx(List.of(
                new SheetData(TABLES, TABLE_COLUMNS, tables), new SheetData(COLUMNS, COLUMN_COLUMNS, columns))),
                counts);
    }

    private static List<String> cells(String... values) {
        return new ArrayList<>(Arrays.asList(values));
    }
}
