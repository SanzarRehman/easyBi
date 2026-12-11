package com.easybi.ai.eval;

import com.easybi.dataset.DatasetModel.Aggregation;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * What an Ask draft's dataset is made of, in source terms: the tables it reads ({@code schema.table}) and, for every
 * field (by name, and by label when no name has it), the source columns ({@code schema.table.column}) behind it. A
 * calculated field keeps its formula; its columns are found when the draft is scored.
 */
public record DraftShape(List<String> tables, Map<String, FieldRef> fields) {

    public DraftShape {
        tables = tables.stream().map(t -> t.toLowerCase(Locale.ROOT)).toList();
        fields = Map.copyOf(fields);
    }

    /**
     * A field: a column (one entry in {@code columns}) or a formula ({@code expression} set, columns empty until
     * resolved). {@code defaultAggregation} is what the field aggregates with when a measure names none.
     */
    public record FieldRef(Set<String> columns, String expression, Aggregation defaultAggregation) {
        public static FieldRef column(String column, Aggregation defaultAggregation) {
            return new FieldRef(Set.of(column.toLowerCase(Locale.ROOT)), null, defaultAggregation);
        }

        public static FieldRef formula(String expression, Aggregation defaultAggregation) {
            return new FieldRef(Set.of(), expression, defaultAggregation);
        }

        public boolean calculated() {
            return expression != null;
        }
    }

    /** Builds a shape: fields are added by name, and by lower-case label unless that is taken. */
    public static final class Builder {
        private final List<String> tables;
        private final Map<String, FieldRef> byName = new LinkedHashMap<>();
        private final Map<String, FieldRef> byLabel = new LinkedHashMap<>();

        public Builder(List<String> tables) {
            this.tables = tables;
        }

        public Builder field(String name, String label, FieldRef ref) {
            if (name != null) {
                byName.put(name, ref);
            }
            if (label != null) {
                byLabel.putIfAbsent(label.toLowerCase(Locale.ROOT), ref);
            }
            return this;
        }

        public DraftShape build() {
            Map<String, FieldRef> all = new LinkedHashMap<>(byName);
            byLabel.forEach(all::putIfAbsent);
            return new DraftShape(tables, all);
        }
    }

    /** The field named {@code name} (exactly, else by label ignoring case), or null. */
    public FieldRef field(String name) {
        if (name == null) {
            return null;
        }
        FieldRef ref = fields.get(name);
        return ref != null ? ref : fields.get(name.toLowerCase(Locale.ROOT));
    }

    /** A shape with extra fields (the query's own calculated fields) that take precedence. */
    public DraftShape with(Map<String, FieldRef> extra) {
        if (extra.isEmpty()) {
            return this;
        }
        Map<String, FieldRef> all = new LinkedHashMap<>(fields);
        all.putAll(extra);
        return new DraftShape(tables, all);
    }
}
