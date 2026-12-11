package com.easybi.ingest;

import java.io.IOException;
import java.util.List;

/**
 * Tabular data read as text, pushed to a handler: first the column source names, then rows (null cells are empty).
 * Pushing suits streaming parsers (Excel's SAX reader); returning false from {@link RowHandler#row} stops early.
 */
public interface RowSource {

    void read(RowHandler handler) throws IOException;

    interface RowHandler {
        void header(List<String> sourceNames);

        /** One row, as long as the header (missing cells are null). Return false to stop reading. */
        boolean row(List<String> values);
    }
}
