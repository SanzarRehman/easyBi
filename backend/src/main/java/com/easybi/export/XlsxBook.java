package com.easybi.export;

import com.easybi.dataset.DatasetModel.DataKind;
import com.easybi.query.QueryCompiler.ResultColumn;
import com.easybi.query.QueryResult;
import java.util.List;

/** What an Excel export holds: sheets of typed columns and rows, with notes under the table. */
public record XlsxBook(List<Sheet> sheets) {

    public XlsxBook {
        sheets = List.copyOf(sheets);
    }

    /** One column: its header text, the kind of its cells, and whether its values are masked (always text). */
    public record Column(String label, DataKind kind, boolean masked) {

        static Column of(ResultColumn c) {
            return new Column(c.label() == null || c.label().isBlank() ? c.name() : c.label(),
                    c.dataType() == null ? DataKind.TEXT : c.dataType(), c.masked());
        }
    }

    /**
     * A sheet: a header row of {@code columns}, then {@code rows} (cells in column order), then {@code notes} (one
     * per row, after a blank row). A sheet without columns only has its notes.
     */
    public record Sheet(String name, List<Column> columns, List<List<Object>> rows, List<String> notes) {

        public Sheet {
            columns = columns == null ? List.of() : List.copyOf(columns);
            rows = rows == null ? List.of() : rows;
            notes = notes == null ? List.of() : List.copyOf(notes);
        }

        /** A sheet of a query result. */
        static Sheet of(String name, QueryResult result, List<String> notes) {
            return new Sheet(name, result.columns().stream().map(Column::of).toList(), result.rows(), notes);
        }

        /** A sheet of label/value pairs (the "About" sheet). */
        static Sheet pairs(String name, List<List<Object>> pairs) {
            return new Sheet(name, List.of(new Column("Item", DataKind.TEXT, false),
                    new Column("Value", DataKind.TEXT, false)), pairs, List.of());
        }
    }
}
