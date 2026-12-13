package com.easybi.ingest.google;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** BigQuery's row format ({@code {"f": [{"v": ...}]}}) as text records keyed by field name. */
final class BigQueryValues {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private BigQueryValues() {
    }

    /** At most {@code limit} rows as records, in field order. */
    static List<Map<String, String>> records(List<JsonNode> fields, JsonNode rows, long limit) {
        List<Map<String, String>> records = new ArrayList<>();
        for (JsonNode row : rows) {
            if (records.size() >= limit) {
                break;
            }
            Map<String, String> record = new LinkedHashMap<>();
            JsonNode cells = row.path("f");
            for (int i = 0; i < fields.size(); i++) {
                record.put(fields.get(i).path("name").asString(), value(fields.get(i), cells.path(i).path("v")));
            }
            records.add(record);
        }
        return records;
    }

    /** One cell: text as BigQuery sends it, timestamps (microseconds) as UTC, nested values as JSON. */
    static String value(JsonNode field, JsonNode v) {
        if (v == null || v.isMissingNode() || v.isNull()) {
            return null;
        }
        String type = field.path("type").asString("");
        if ("REPEATED".equals(field.path("mode").asString("")) || type.equals("RECORD") || type.equals("STRUCT")
                || !v.isValueNode()) {
            return JSON.writeValueAsString(plain(v));
        }
        String text = v.asString();
        if (type.equals("TIMESTAMP")) {
            BigDecimal micros = new BigDecimal(text);
            long seconds = micros.divideToIntegralValue(BigDecimal.valueOf(1_000_000)).longValue();
            long nanos = micros.remainder(BigDecimal.valueOf(1_000_000)).longValue() * 1000;
            if (nanos < 0) {
                seconds--;
                nanos += 1_000_000_000;
            }
            return LocalDateTime.ofInstant(Instant.ofEpochSecond(seconds, nanos), ZoneOffset.UTC).toString();
        }
        return text;
    }

    /** Strips BigQuery's {@code {"v": ...}} and {@code {"f": [...]}} wrappers from nested values. */
    private static Object plain(JsonNode v) {
        if (v.isArray()) {
            List<Object> items = new ArrayList<>();
            v.forEach(item -> items.add(plain(item)));
            return items;
        }
        if (v.isObject()) {
            if (v.has("v")) {
                return plain(v.get("v"));
            }
            if (v.has("f")) {
                return plain(v.get("f"));
            }
        }
        return v.isNull() ? null : v.isValueNode() ? v.asString() : v;
    }
}
