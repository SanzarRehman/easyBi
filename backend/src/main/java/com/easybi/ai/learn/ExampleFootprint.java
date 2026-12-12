package com.easybi.ai.learn;

import com.easybi.dataset.DatasetModel.CalculatedField;
import com.easybi.dataset.DatasetModel.Dataset;
import com.easybi.dataset.DatasetModel.DatasetField;
import com.easybi.dataset.DatasetModel.DatasetTable;
import com.easybi.dataset.DatasetModel.JoinColumn;
import com.easybi.query.QueryDefinition;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What an example's answer reads: the tables of its dataset, the columns its query uses (directly, through its own
 * formulas, or through the dataset's calculated fields), and whether it holds literal values (filter values, text in
 * formulas). An example is shown only to a caller who may read all of it, so that it cannot carry a hidden column's
 * name or a value the caller's row policy hides.
 */
public record ExampleFootprint(List<Long> tableIds, List<ColumnRef> columns, boolean filterValues) {

    public record ColumnRef(long tableId, String column) {
    }

    private static final Pattern REFERENCE = Pattern.compile("\\[([^\\]]+)]");

    /**
     * For an example on a proposed dataset, which the model sees whole: every field's column and every join column
     * counts, not only what the query uses.
     */
    public static ExampleFootprint whole(Dataset dataset, QueryDefinition query) {
        ExampleFootprint used = of(dataset, query);
        Map<String, Long> tableOf = new HashMap<>();
        for (DatasetTable t : dataset.tables()) {
            tableOf.put(t.alias(), t.tableId());
        }
        Set<ColumnRef> columns = new LinkedHashSet<>(used.columns());
        for (DatasetField f : dataset.fields()) {
            Long table = tableOf.get(f.tableAlias());
            if (table != null && f.column() != null) {
                columns.add(new ColumnRef(table, f.column()));
            }
        }
        for (DatasetTable t : dataset.tables()) {
            Long parent = t.parentAlias() == null ? null : tableOf.get(t.parentAlias());
            for (JoinColumn j : t.joinColumns()) {
                columns.add(new ColumnRef(t.tableId(), j.childColumn()));
                if (parent != null) {
                    columns.add(new ColumnRef(parent, j.parentColumn()));
                }
            }
        }
        return new ExampleFootprint(used.tableIds(), List.copyOf(columns), used.filterValues());
    }

    public static ExampleFootprint of(Dataset dataset, QueryDefinition query) {
        Set<String> used = new HashSet<>();
        boolean values = false;
        for (QueryDefinition.Dimension d : query.dimensions()) {
            add(used, d.field());
        }
        for (QueryDefinition.Measure m : query.measures()) {
            add(used, m.field());
        }
        for (QueryDefinition.Filter f : query.filters()) {
            add(used, f.field());
            values |= hasValues(f.values());
        }
        for (QueryDefinition.Sort s : query.sort()) {
            add(used, s.field());
        }
        for (QueryDefinition.HavingFilter h : query.having()) {
            add(used, h.field());
            values |= hasValues(h.values());
        }
        if (query.topN() != null) {
            add(used, query.topN().field());
        }
        Deque<String> formulas = new ArrayDeque<>();
        for (QueryDefinition.CalculatedField c : query.calculatedFields()) {
            formulas.add(Objects.requireNonNullElse(c.expression(), ""));
        }
        Map<String, CalculatedField> datasetFormulas = new HashMap<>();
        for (CalculatedField c : dataset.calculatedFields()) {
            datasetFormulas.put(key(c.name()), c);
        }
        Set<String> expanded = new HashSet<>();
        for (String name : List.copyOf(used)) {
            expand(name, datasetFormulas, expanded, formulas);
        }
        while (!formulas.isEmpty()) {
            String formula = formulas.poll();
            values |= formula.indexOf('\'') >= 0;
            Matcher m = REFERENCE.matcher(formula);
            while (m.find()) {
                String name = key(m.group(1));
                if (used.add(name)) {
                    expand(name, datasetFormulas, expanded, formulas);
                }
            }
        }
        Map<String, Long> tableOf = new HashMap<>();
        List<Long> tables = new ArrayList<>();
        for (DatasetTable t : dataset.tables()) {
            if (t.active()) {
                tableOf.put(t.alias(), t.tableId());
                tables.add(t.tableId());
            }
        }
        Set<ColumnRef> columns = new LinkedHashSet<>();
        for (DatasetField f : dataset.fields()) {
            Long table = tableOf.get(f.tableAlias());
            if (table != null && f.column() != null && used.contains(key(f.name()))) {
                columns.add(new ColumnRef(table, f.column()));
            }
        }
        return new ExampleFootprint(List.copyOf(new LinkedHashSet<>(tables)), List.copyOf(columns), values);
    }

    private static void expand(String name, Map<String, CalculatedField> datasetFormulas, Set<String> expanded,
                               Deque<String> formulas) {
        CalculatedField c = datasetFormulas.get(name);
        if (c != null && expanded.add(name)) {
            formulas.add(Objects.requireNonNullElse(c.expression(), ""));
        }
    }

    private static void add(Set<String> used, String field) {
        if (field != null && !field.isBlank()) {
            used.add(key(field));
        }
    }

    private static boolean hasValues(List<Object> values) {
        return values != null && values.stream().anyMatch(Objects::nonNull);
    }

    private static String key(String name) {
        return name.trim().toLowerCase(Locale.ROOT);
    }
}
