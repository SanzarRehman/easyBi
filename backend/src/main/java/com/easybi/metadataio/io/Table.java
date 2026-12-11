package com.easybi.metadataio.io;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * One sheet (or CSV file) as read: lower-case header names and the non-blank data rows. {@code number} is the row's
 * 1-based position under the header.
 */
public record Table(String name, List<String> headers, List<Row> rows) {

    public Table {
        headers = List.copyOf(headers);
        rows = List.copyOf(rows);
    }

    public record Row(int number, Map<String, String> values) {

        /** The trimmed value of a column, or null when blank or missing. */
        public String get(String header) {
            String value = values.get(header);
            if (value == null) {
                return null;
            }
            String trimmed = value.strip();
            return trimmed.isEmpty() ? null : trimmed;
        }

        public Optional<String> optional(String header) {
            return Optional.ofNullable(get(header));
        }
    }

    public boolean has(String header) {
        return headers.contains(header);
    }
}
