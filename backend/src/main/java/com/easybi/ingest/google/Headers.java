package com.easybi.ingest.google;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Column source names for rows of cells: the header's names, blanks and repeats made unique. */
final class Headers {

    private Headers() {
    }

    /** {@code width} names: the header's (trimmed), {@code column_<n>} for blanks, {@code name_2} for repeats. */
    static List<String> unique(List<String> header, int width) {
        List<String> names = new ArrayList<>(width);
        Set<String> taken = new HashSet<>();
        for (int i = 0; i < width; i++) {
            String raw = i < header.size() && header.get(i) != null ? header.get(i).trim() : "";
            String base = raw.isEmpty() ? "column_" + (i + 1) : raw;
            String name = base;
            for (int n = 2; !taken.add(name); n++) {
                name = base + "_" + n;
            }
            names.add(name);
        }
        return names;
    }

    /** Rows as records keyed by the names, in column order; missing and empty cells are null. */
    static List<Map<String, String>> records(List<String> names, List<List<String>> rows) {
        List<Map<String, String>> records = new ArrayList<>(rows.size());
        for (List<String> row : rows) {
            if (row.stream().allMatch(c -> c == null || c.isEmpty())) {
                continue;
            }
            Map<String, String> record = new LinkedHashMap<>();
            for (int i = 0; i < names.size(); i++) {
                String cell = i < row.size() ? row.get(i) : null;
                record.put(names.get(i), cell == null || cell.isEmpty() ? null : cell);
            }
            records.add(record);
        }
        return records;
    }
}
