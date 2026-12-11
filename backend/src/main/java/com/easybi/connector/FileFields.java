package com.easybi.connector;

import java.util.List;

/** Parse settings shared by file connectors. */
final class FileFields {

    private FileFields() {
    }

    static FieldDescriptor hasHeader() {
        return FieldDescriptor.bool("hasHeader", "First row has column names", true, null);
    }

    static FieldDescriptor dateFormats() {
        return FieldDescriptor.list("dateFormats", "Date formats",
                "Java date patterns tried in order, e.g. dd.MM.yyyy or MM/dd/yyyy HH:mm. Empty: ISO dates and "
                        + "common day-first and month-first forms.").inAdvanced();
    }

    static FieldDescriptor invalidValues() {
        return FieldDescriptor.select("invalidValues", "Values that do not fit their column", "FAIL",
                FieldDescriptor.options("FAIL", "Stop the import", "NULL", "Leave the cell empty"), null)
                .inAdvanced();
    }

    static List<FieldDescriptor> none() {
        return List.of();
    }
}
