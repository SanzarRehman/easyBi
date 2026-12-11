package com.easybi.metadataio.glossary;

import java.util.List;

/**
 * The columns of glossary files. XLSX has one sheet per record type (Domains, Terms, Mappings); CSV has one file
 * with every column and a {@code record} column (DOMAIN, TERM or MAPPING) saying which ones a row uses.
 * Lists inside a cell (synonyms) are separated by {@code |}.
 */
final class GlossaryFormat {

    static final String DOMAINS = "Domains";
    static final String TERMS = "Terms";
    static final String MAPPINGS = "Mappings";

    static final List<String> DOMAIN_COLUMNS = List.of("key", "name", "description", "parent_key", "owner");
    /** {@code status} is exported for information; an import never sets it (see asApproved). */
    static final List<String> TERM_COLUMNS = List.of("key", "name", "definition", "domain_key", "owner", "certified",
            "synonyms", "status");
    /** Catalog targets by connection key, schema, table (and column); datasets by key (and field). */
    static final List<String> MAPPING_COLUMNS = List.of("term_key", "target_type", "connection", "schema", "table",
            "column", "dataset", "field");

    static final List<String> CSV_COLUMNS = List.of("record", "key", "name", "description", "definition",
            "parent_key", "domain_key", "owner", "certified", "synonyms", "status", "term_key", "target_type",
            "connection", "schema", "table", "column", "dataset", "field");

    static final String SEPARATOR = "|";

    private GlossaryFormat() {
    }
}
