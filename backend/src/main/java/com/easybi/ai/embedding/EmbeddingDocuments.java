package com.easybi.ai.embedding;

import com.easybi.catalog.scan.SchemaFilter;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The texts that are embedded, built from the platform database: active catalog tables (name, description, column
 * names) and columns (name, type, description) of the in-scope schemas, approved glossary terms (name, synonyms,
 * definition), datasets (name, description) and dataset fields (label, name, description, formula of a calculated
 * field). Identifiers are also spelled as words ({@code act_ru_task} adds "act ru task"). Rejected AI descriptions
 * are left out. Each text carries a SHA-256 hash, so unchanged objects are not embedded again.
 */
@Component
public class EmbeddingDocuments {

    public enum ObjectType { TABLE, COLUMN, GLOSSARY_TERM, DATASET, DATASET_FIELD }

    /** One text to embed and what a search hit on it points to. */
    public record Document(String key, ObjectType type, Long tableId, Long termId, Long datasetId, String text,
                           String hash) {
    }

    static final int MAX_COLUMNS_IN_TABLE_TEXT = 120;

    private final JdbcClient jdbc;
    private final SchemaFilter scope;
    private final int maxChars;

    public EmbeddingDocuments(JdbcClient jdbc, EmbeddingProperties properties) {
        this.jdbc = jdbc;
        this.scope = new SchemaFilter(properties.scopeSchemas(), List.of());
        this.maxChars = properties.maxTextChars();
    }

    public boolean inScope(String schema) {
        return schema != null && scope.accepts(schema);
    }

    public List<Document> collect() {
        List<Document> documents = new ArrayList<>();
        tables(documents);
        columns(documents);
        glossary(documents);
        datasets(documents);
        return documents;
    }

    private void tables(List<Document> out) {
        Map<Long, List<String>> columns = new HashMap<>();
        jdbc.sql("""
                        select c.table_id, c.name, s.name as schema_name from bi_column c
                        join bi_table t on t.id = c.table_id and t.status = 'ACTIVE'
                        join bi_schema s on s.id = t.schema_id
                        order by c.table_id, c.ordinal""")
                .query(rs -> {
                    if (inScope(rs.getString("schema_name"))) {
                        List<String> list = columns.computeIfAbsent(rs.getLong("table_id"), k -> new ArrayList<>());
                        if (list.size() < MAX_COLUMNS_IN_TABLE_TEXT) {
                            list.add(rs.getString("name"));
                        }
                    }
                });
        jdbc.sql("""
                        select t.id, s.name as schema_name, t.name, t.object_type, t.db_comment,
                               case when t.ai_status <> 'REJECTED' then t.ai_description end as ai_description
                        from bi_table t join bi_schema s on s.id = t.schema_id
                        where t.status = 'ACTIVE' order by t.id""")
                .query(rs -> {
                    if (!inScope(rs.getString("schema_name"))) {
                        return;
                    }
                    long id = rs.getLong("id");
                    StringBuilder text = new StringBuilder();
                    text.append(rs.getString("object_type").equals("VIEW") ? "View " : "Table ")
                            .append(rs.getString("schema_name")).append('.').append(rs.getString("name"))
                            .append(" (").append(words(rs.getString("name"))).append(").");
                    description(text, rs.getString("db_comment"), rs.getString("ai_description"));
                    List<String> names = columns.getOrDefault(id, List.of());
                    if (!names.isEmpty()) {
                        text.append(" Columns: ").append(String.join(", ", names)).append('.');
                    }
                    out.add(document("TABLE:" + id, ObjectType.TABLE, id, null, null, text.toString()));
                });
    }

    private void columns(List<Document> out) {
        jdbc.sql("""
                        select c.id, c.table_id, s.name as schema_name, t.name as table_name, c.name, c.data_type,
                               c.db_comment, case when c.ai_status <> 'REJECTED' then c.ai_description end as ai_description
                        from bi_column c
                        join bi_table t on t.id = c.table_id and t.status = 'ACTIVE'
                        join bi_schema s on s.id = t.schema_id
                        order by c.id""")
                .query(rs -> {
                    if (!inScope(rs.getString("schema_name"))) {
                        return;
                    }
                    StringBuilder text = new StringBuilder("Column ").append(rs.getString("name")).append(" (")
                            .append(words(rs.getString("name"))).append(") of table ")
                            .append(rs.getString("schema_name")).append('.').append(rs.getString("table_name"))
                            .append(" (").append(words(rs.getString("table_name"))).append("), type ")
                            .append(rs.getString("data_type")).append('.');
                    description(text, rs.getString("db_comment"), rs.getString("ai_description"));
                    out.add(document("COLUMN:" + rs.getLong("id"), ObjectType.COLUMN, rs.getLong("table_id"), null,
                            null, text.toString()));
                });
    }

    private void glossary(List<Document> out) {
        Map<Long, List<String>> synonyms = new HashMap<>();
        jdbc.sql("""
                        select s.term_id, s.synonym from glossary_synonym s
                        join glossary_term t on t.id = s.term_id and t.status = 'APPROVED'
                        order by s.term_id, lower(s.synonym)""")
                .query(rs -> {
                    synonyms.computeIfAbsent(rs.getLong(1), k -> new ArrayList<>()).add(rs.getString(2));
                });
        jdbc.sql("select id, name, definition from glossary_term where status = 'APPROVED' order by id")
                .query(rs -> {
                    long id = rs.getLong("id");
                    StringBuilder text = new StringBuilder("Business term ").append(rs.getString("name")).append('.');
                    List<String> names = synonyms.getOrDefault(id, List.of());
                    if (!names.isEmpty()) {
                        text.append(" Also called: ").append(String.join(", ", names)).append('.');
                    }
                    text.append(" Definition: ").append(rs.getString("definition"));
                    out.add(document("GLOSSARY_TERM:" + id, ObjectType.GLOSSARY_TERM, null, id, null,
                            text.toString()));
                });
    }

    private void datasets(List<Document> out) {
        jdbc.sql("select id, name, description from bi_dataset order by id")
                .query(rs -> {
                    long id = rs.getLong("id");
                    StringBuilder text = new StringBuilder("Dataset ").append(rs.getString("name")).append('.');
                    description(text, rs.getString("description"), null);
                    out.add(document("DATASET:" + id, ObjectType.DATASET, null, null, id, text.toString()));
                });
        jdbc.sql("""
                        select f.dataset_id, f.name, f.label, f.description, null as expression, d.name as dataset_name
                        from bi_dataset_field f join bi_dataset d on d.id = f.dataset_id
                        union all
                        select f.dataset_id, f.name, f.label, f.description, f.expression, d.name
                        from bi_dataset_calculated_field f join bi_dataset d on d.id = f.dataset_id
                        order by 1, 2""")
                .query(rs -> {
                    long datasetId = rs.getLong("dataset_id");
                    StringBuilder text = new StringBuilder("Field ").append(rs.getString("label")).append(" (")
                            .append(words(rs.getString("name"))).append(") of dataset ")
                            .append(rs.getString("dataset_name")).append('.');
                    description(text, rs.getString("description"), null);
                    if (rs.getString("expression") != null) {
                        text.append(" Formula: ").append(rs.getString("expression"));
                    }
                    out.add(document("DATASET_FIELD:" + datasetId + ":" + rs.getString("name"),
                            ObjectType.DATASET_FIELD, null, null, datasetId, text.toString()));
                });
    }

    private Document document(String key, ObjectType type, Long tableId, Long termId, Long datasetId, String text) {
        String capped = text.length() <= maxChars ? text : text.substring(0, maxChars);
        return new Document(key, type, tableId, termId, datasetId, capped, sha256(capped));
    }

    private static void description(StringBuilder text, String first, String second) {
        String description = first != null && !first.isBlank() ? first : second;
        if (description != null && !description.isBlank()) {
            text.append(" Description: ").append(description.replaceAll("\\s+", " ").trim());
        }
    }

    /** An identifier as words: {@code act_ru_task} → "act ru task", {@code orderDate} → "order date". */
    static String words(String identifier) {
        return identifier.replaceAll("([a-z0-9])([A-Z])", "$1 $2").replaceAll("[_\\W]+", " ").trim()
                .toLowerCase(java.util.Locale.ROOT);
    }

    static String sha256(String text) {
        try {
            return java.util.HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
