package com.easybi.catalog.scan;

/**
 * Stable identifiers for catalog objects: {@code source/schema/object[/column]} (section 6.3).
 * Names keep their exact case; a {@code /} inside a name is escaped so identifiers stay unambiguous.
 */
public final class CanonicalIds {

    private CanonicalIds() {
    }

    public static String schema(String sourceId, String schema) {
        return sourceId + "/" + escape(schema);
    }

    public static String table(String sourceId, String schema, String table) {
        return schema(sourceId, schema) + "/" + escape(table);
    }

    static String escape(String name) {
        return name.replace("%", "%25").replace("/", "%2F");
    }
}
