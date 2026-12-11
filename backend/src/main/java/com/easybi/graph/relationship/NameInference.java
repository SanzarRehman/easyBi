package com.easybi.graph.relationship;

import com.easybi.dataset.DatasetModel.DataKind;
import com.easybi.graph.relationship.RelationshipModel.Cardinality;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Candidate joins from column names (KG-03, KG-04). Pure logic over catalog facts, so it is cheap and testable.
 *
 * <p>Two rules, both requiring compatible data types:
 * <ul>
 *   <li><b>Column suffix names a table</b>: {@code customer_id} (or {@code proc_def_id_}) matches a table whose name,
 *   singular, or name without an {@code act_xx_} prefix is {@code customer} ({@code procdef}), when that table has a
 *   single-column primary key named like the suffix ({@code id}, {@code id_}).</li>
 *   <li><b>Same-name key</b>: a column named exactly like another table's single-column primary key, when that key
 *   name is specific ({@code employee_no}, not {@code id}).</li>
 * </ul>
 * Columns already covered by a declared foreign key are never proposed. Candidates are never certain: confidence is
 * at most 0.95, lower when a column could point at several tables.
 */
public final class NameInference {

    private static final Pattern ACT_PREFIX = Pattern.compile("^act_[a-z0-9]+_(.+)$");
    private static final Set<String> GENERIC_KEYS = Set.of("id", "key", "code", "uuid", "guid", "pk", "no", "num");

    private NameInference() {
    }

    public record Column(String name, String dataType) {
    }

    /**
     * A catalog table as inference sees it. {@code primaryKey}: its primary-key columns; {@code uniqueColumns}:
     * columns that are unique on their own; {@code foreignKeyColumns}: columns used by a declared foreign key.
     */
    public record Table(long id, String canonicalId, String schema, String name, boolean view, List<Column> columns,
                        List<String> primaryKey, Set<String> uniqueColumns, Set<String> foreignKeyColumns) {
    }

    public record Candidate(Table source, Column sourceColumn, Table target, Column targetColumn, String rule,
                            String matchedName, double confidence, Cardinality cardinality, int competingTargets) {
    }

    private record Target(Table table, Column key, Set<String> names) {
    }

    /** Candidates in a stable order (source schema, table, column, target), at most {@code max}. */
    public static List<Candidate> infer(List<Table> tables, int max) {
        List<Target> targets = new ArrayList<>();
        for (Table t : tables) {
            if (!t.view() && t.primaryKey().size() == 1) {
                t.columns().stream().filter(c -> c.name().equals(t.primaryKey().getFirst())).findFirst()
                        .ifPresent(key -> targets.add(new Target(t, key, entityNames(t.name()))));
            }
        }
        List<Candidate> result = new ArrayList<>();
        List<Table> sorted = tables.stream()
                .sorted(Comparator.comparing(Table::schema).thenComparing(Table::name)).toList();
        for (Table source : sorted) {
            for (Column column : source.columns()) {
                if (source.foreignKeyColumns().contains(column.name())) {
                    continue;
                }
                List<Candidate> forColumn = forColumn(source, column, targets);
                for (Candidate c : forColumn) {
                    if (result.size() >= max) {
                        return result;
                    }
                    result.add(c);
                }
            }
        }
        return result;
    }

    private static List<Candidate> forColumn(Table source, Column column, List<Target> targets) {
        String col = normalize(column.name());
        Map<Target, String[]> matches = new LinkedHashMap<>();
        for (Target target : targets) {
            boolean sameColumn = target.table().id() == source.id() && target.key().name().equals(column.name());
            if (sameColumn || !compatible(column, target.key())) {
                continue;
            }
            String key = normalize(target.key().name());
            String base = baseName(col, key);
            if (base != null && target.names().contains(squash(base))) {
                matches.put(target, new String[] {"COLUMN_SUFFIX_MATCHES_TABLE", base});
            } else if (!GENERIC_KEYS.contains(key) && col.equals(key) && target.table().id() != source.id()) {
                matches.put(target, new String[] {"SAME_NAME_KEY", key});
            }
        }
        List<Candidate> out = new ArrayList<>();
        int competing = matches.size();
        for (Map.Entry<Target, String[]> m : matches.entrySet()) {
            Target target = m.getKey();
            String rule = m.getValue()[0];
            double confidence = "SAME_NAME_KEY".equals(rule) ? 0.65 : 0.70;
            if (column.dataType().equalsIgnoreCase(target.key().dataType())) {
                confidence += 0.10;
            }
            if ("COLUMN_SUFFIX_MATCHES_TABLE".equals(rule)
                    && !squash(m.getValue()[1]).equals(squash(normalize(target.table().name())))) {
                confidence -= 0.05; // matched a singular or prefix-less form, not the exact table name
            }
            confidence -= 0.15 * (competing - 1);
            confidence = Math.max(0.30, Math.min(0.95, confidence));
            Cardinality cardinality = source.uniqueColumns().contains(column.name()) ? Cardinality.ONE_TO_ONE
                    : Cardinality.MANY_TO_ONE;
            out.add(new Candidate(source, column, target.table(), target.key(), rule, m.getValue()[1],
                    Math.round(confidence * 1000) / 1000.0, cardinality, competing));
        }
        return out;
    }

    /** {@code customer_id} with key {@code id} → {@code customer}; null when the column does not end with the key. */
    static String baseName(String column, String key) {
        if (column.length() > key.length() + 1 && column.endsWith("_" + key)) {
            return column.substring(0, column.length() - key.length() - 1);
        }
        if (column.length() > key.length() && column.endsWith(key) && key.length() >= 2) {
            return column.substring(0, column.length() - key.length());
        }
        return null;
    }

    /** The names a table can be referred to by, squashed: itself, singular, and without an act_xx_ prefix. */
    static Set<String> entityNames(String tableName) {
        Set<String> names = new LinkedHashSet<>();
        String n = normalize(tableName);
        names.add(n);
        Matcher act = ACT_PREFIX.matcher(n);
        if (act.matches()) {
            names.add(act.group(1));
        }
        for (String name : List.copyOf(names)) {
            names.add(singular(name));
        }
        Set<String> squashed = new LinkedHashSet<>();
        names.forEach(name -> squashed.add(squash(name)));
        return squashed;
    }

    static String singular(String name) {
        if (name.endsWith("ies") && name.length() > 4) {
            return name.substring(0, name.length() - 3) + "y";
        }
        if (name.endsWith("s") && !name.endsWith("ss") && name.length() > 3) {
            return name.substring(0, name.length() - 1);
        }
        return name;
    }

    /** Lower case without leading or trailing underscores: {@code PROC_DEF_ID_} → {@code proc_def_id}. */
    static String normalize(String name) {
        return name.toLowerCase(Locale.ROOT).replaceAll("^_+|_+$", "");
    }

    private static String squash(String name) {
        return name.replace("_", "");
    }

    static boolean compatible(Column a, Column b) {
        return DataKind.of(a.dataType()) == DataKind.of(b.dataType());
    }
}
