package com.easybi.ingest;

import com.easybi.connector.ConnectorFields;
import com.easybi.ingest.ImportApi.ColumnRequest;
import com.easybi.ingest.ImportApi.ColumnView;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Reads a sample of tabular data: the first rows for the preview and the inferred column types. */
public final class Inference {

    private Inference() {
    }

    /** The sample: column views (inferred) and the first rows as read. */
    public record Sample(List<ColumnView> columns, List<List<String>> rows) {
    }

    /** Reads up to {@code sampleRows} rows of a source; keeps {@code previewRows} of them. */
    public static Sample sample(RowSource source, Values.Parsing parsing, int sampleRows, int previewRows)
            throws IOException {
        List<String> header = new ArrayList<>();
        List<Values.Detector> detectors = new ArrayList<>();
        List<List<String>> rows = new ArrayList<>();
        int[] seen = {0};
        source.read(new RowSource.RowHandler() {
            @Override
            public void header(List<String> sourceNames) {
                header.addAll(sourceNames);
                sourceNames.forEach(n -> detectors.add(new Values.Detector(parsing)));
            }

            @Override
            public boolean row(List<String> values) {
                for (int i = 0; i < detectors.size(); i++) {
                    detectors.get(i).accept(i < values.size() ? values.get(i) : null);
                }
                if (rows.size() < previewRows) {
                    rows.add(java.util.Collections.unmodifiableList(new ArrayList<>(values)));
                }
                return ++seen[0] < sampleRows;
            }
        });
        return new Sample(views(header, detectors), List.copyOf(rows));
    }

    /** Infers columns from flattened records (APIs): every key seen, in order of first appearance. */
    public static Sample sample(List<Map<String, String>> records, Values.Parsing parsing, int previewRows) {
        List<String> keys = ApiFetcher.keys(records);
        List<Values.Detector> detectors = keys.stream().map(k -> new Values.Detector(parsing)).toList();
        List<List<String>> rows = new ArrayList<>();
        for (Map<String, String> record : records) {
            List<String> row = new ArrayList<>(keys.size());
            for (int i = 0; i < keys.size(); i++) {
                String v = record.get(keys.get(i));
                detectors.get(i).accept(v);
                row.add(v);
            }
            if (rows.size() < previewRows) {
                rows.add(java.util.Collections.unmodifiableList(row));
            }
        }
        return new Sample(views(keys, detectors), List.copyOf(rows));
    }

    private static List<ColumnView> views(List<String> sourceNames, List<Values.Detector> detectors) {
        List<String> names = Names.columns(sourceNames);
        List<ColumnView> views = new ArrayList<>(names.size());
        for (int i = 0; i < names.size(); i++) {
            Values.Detected d = detectors.get(i).result();
            views.add(new ColumnView(names.get(i), sourceNames.get(i), d.type(), d.format(), d.nullable()));
        }
        return List.copyOf(views);
    }

    /**
     * The columns to import: the inferred ones with the client's overrides (matched by source name) applied.
     * Names are checked and must stay unique.
     */
    public static List<ColumnSpec> resolve(List<ColumnView> inferred, List<ColumnRequest> overrides) {
        Map<String, ColumnRequest> bySource = new HashMap<>();
        Set<String> known = new HashSet<>();
        inferred.forEach(c -> known.add(c.sourceName()));
        for (ColumnRequest o : overrides == null ? List.<ColumnRequest>of() : overrides) {
            if (o == null || o.sourceName() == null || !known.contains(o.sourceName())) {
                throw ConnectorFields.bad("Unknown column '" + ConnectorFields.shorten(
                        o == null ? "null" : String.valueOf(o.sourceName())) + "'");
            }
            bySource.put(o.sourceName(), o);
        }
        List<ColumnSpec> result = new ArrayList<>();
        Set<String> names = new HashSet<>();
        for (ColumnView c : inferred) {
            ColumnRequest o = bySource.get(c.sourceName());
            if (o != null && Boolean.TRUE.equals(o.skip())) {
                continue;
            }
            String name = o != null && o.name() != null && !o.name().isBlank() ? o.name().trim() : c.name();
            if (!Names.VALID.matcher(name).matches()) {
                throw ConnectorFields.bad("The column name '" + ConnectorFields.shorten(name) + "' must start with "
                        + "a letter and use only a-z, 0-9 and _ (max 63)");
            }
            if (!names.add(name)) {
                throw ConnectorFields.bad("The column name '" + name + "' is used twice");
            }
            ColumnType type = o != null && o.type() != null ? o.type() : c.type();
            String format = o != null && o.format() != null && !o.format().isBlank() ? o.format().trim()
                    : type == c.type() ? c.format() : null;
            if (format != null && (type == ColumnType.DATE || type == ColumnType.TIMESTAMP)) {
                format = checkFormat(format);
            }
            result.add(new ColumnSpec(c.sourceName(), name, type,
                    type == ColumnType.DATE || type == ColumnType.TIMESTAMP ? format : null));
        }
        if (result.isEmpty()) {
            throw ConnectorFields.bad("At least one column must be imported");
        }
        return List.copyOf(result);
    }

    private static String checkFormat(String format) {
        if (Values.ISO.equals(format)) {
            return format;
        }
        if (format.length() > 60) {
            throw ConnectorFields.bad("The date format is too long");
        }
        try {
            String strict = Values.strict(format);
            java.time.format.DateTimeFormatter.ofPattern(strict);
            return strict;
        } catch (IllegalArgumentException e) {
            throw ConnectorFields.bad("The date format '" + ConnectorFields.shorten(format) + "' is not valid");
        }
    }

    /** For each column, its position in the header (the n-th column with a repeated name takes the n-th). */
    public static int[] positions(List<String> header, List<ColumnSpec> columns) {
        int[] positions = new int[columns.size()];
        Set<Integer> used = new HashSet<>();
        for (int i = 0; i < columns.size(); i++) {
            positions[i] = -1;
            for (int j = 0; j < header.size(); j++) {
                if (header.get(j).equals(columns.get(i).sourceName()) && used.add(j)) {
                    positions[i] = j;
                    break;
                }
            }
        }
        return positions;
    }
}
