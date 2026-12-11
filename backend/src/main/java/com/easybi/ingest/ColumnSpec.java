package com.easybi.ingest;

/**
 * One column of an imported table: where it comes from ({@code sourceName}: the header, the column letter, or the
 * flattened JSON path such as {@code customer.name}), its table column name and type, and for dates the pattern
 * its values are read with ({@code ISO} or a Java pattern; null: try the usual ones).
 */
public record ColumnSpec(String sourceName, String name, ColumnType type, String format) {
}
