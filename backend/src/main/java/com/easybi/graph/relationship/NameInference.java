package com.easybi.graph.relationship;

import com.easybi.dataset.DatasetModel.DataKind;
import com.easybi.graph.relationship.RelationshipModel.Cardinality;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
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
 * <p>A target is always a key: a table's single-column primary key or a column that is unique on its own (catalog
 * metadata), so a pair that is non-key on both sides is never proposed. Two rules, both requiring compatible data
 * types:
 * <ul>
 *   <li><b>Column suffix names a table</b>: {@code customer_id} (or {@code proc_def_id_}) matches a table whose name,
 *   singular, or name without an {@code act_xx_} prefix is {@code customer} ({@code procdef}), when that table has a
 *   key column named like the suffix ({@code id}, {@code id_}).</li>
 *   <li><b>Same-name key</b>: a column named exactly like another table's key, when that key name is specific
 *   ({@code employee_no}, not {@code id}) and only one table has it as a key. Not proposed when the column is also
 *   its own table's primary key, nor between tables that are copies of each other (most of their column names are
 *   the same, as with {@code x} and {@code x_migration}). Names that do not look like identifiers
 *   ({@code process_key}, unlike {@code employee_no} or {@code legacy_id}) get a lower confidence.</li>
 * </ul>
 * Columns already covered by a declared foreign key are never proposed. Candidates are never certain: confidence is
 * at most 0.95, lower when a column could point at several tables; candidates under {@code minConfidence} are
 * dropped.
 */
public final class NameInference {

    private static final Pattern ACT_PREFIX = Pattern.compile("^act_[a-z0-9]+_(.+)$");
    private static final Set<String> GENERIC_KEYS = Set.of("id", "key", "code", "uuid", "guid", "pk", "no", "num");
    /** Endings of names that identify something (after normalising): same-name matches on them are stronger. */
    private static final Pattern ID_LIKE = Pattern.compile(".*(id|_no|_nr|_num|_number|_code|uuid|guid)$");
    /** Share of column names two tables must have in common to count as copies of each other. */
    static final double COPY_SIMILARITY = 0.6;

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
        return infer(tables, max, 0);
    }

    /** Like {@link #infer(List, int)}, leaving out candidates with a confidence under {@code minConfidence}. */
    public static List<Candidate> infer(List<Table> tables, int max, double minConfidence) {
        List<Target> targets = new ArrayList<>();
        Map<String, Integer> keyNames = new HashMap<>();
        for (Table t : tables) {
            if (t.view()) {
                continue;
            }
            Set<String> keys = new LinkedHashSet<>();
            if (t.primaryKey().size() == 1) {
                keys.add(t.primaryKey().getFirst());
            }
            t.uniqueColumns().stream().sorted().forEach(keys::add);
            for (Column key : t.columns()) {
                if (keys.contains(key.name())) {
                    targets.add(new Target(t, key, entityNames(t.name())));
                    keyNames.merge(normalize(key.name()), 1, Integer::sum);
                }
            }
        }
        Context context = new Context(keyNames, new HashMap<>());
        List<Candidate> result = new ArrayList<>();
        List<Table> sorted = tables.stream()
                .sorted(Comparator.comparing(Table::schema).thenComparing(Table::name)).toList();
        for (Table source : sorted) {
            for (Column column : source.columns()) {
                if (source.foreignKeyColumns().contains(column.name())) {
                    continue;
                }
                List<Candidate> forColumn = forColumn(source, column, targets, context);
                for (Candidate c : forColumn) {
                    if (c.confidence() < minConfidence) {
                        continue;
                    }
                    if (result.size() >= max) {
                        return result;
                    }
                    result.add(c);
                }
            }
        }
        return result;
    }

    /** How often each key name occurs as a key, and which table pairs are copies (cached). */
    private record Context(Map<String, Integer> keyNames, Map<String, Boolean> copies) {
        boolean copies(Table a, Table b) {
            String pair = Math.min(a.id(), b.id()) + ":" + Math.max(a.id(), b.id());
            return copies.computeIfAbsent(pair, p -> NameInference.copies(a, b));
        }
    }

    private static List<Candidate> forColumn(Table source, Column column, List<Target> targets, Context context) {
        String col = normalize(column.name());
        boolean sourceKey = source.primaryKey().size() == 1 && source.primaryKey().getFirst().equals(column.name());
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
            } else if (!GENERIC_KEYS.contains(key) && col.equals(key) && target.table().id() != source.id()
                    && !sourceKey && context.keyNames().getOrDefault(key, 0) == 1
                    && !context.copies(source, target.table())) {
                matches.put(target, new String[] {"SAME_NAME_KEY", key});
            }
        }
        List<Candidate> out = new ArrayList<>();
        int competing = matches.size();
        for (Map.Entry<Target, String[]> m : matches.entrySet()) {
            Target target = m.getKey();
            String rule = m.getValue()[0];
            double confidence = "SAME_NAME_KEY".equals(rule) ? (idLike(m.getValue()[1]) ? 0.65 : 0.35) : 0.70;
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

    /** Whether a (normalised) name looks like an identifier: {@code legacy_id}, {@code employee_no}. */
    static boolean idLike(String name) {
        return ID_LIKE.matcher(name).matches();
    }

    /**
     * Whether two tables are copies of each other (a table and its migration, history or staging copy): at least
     * three column names in common, and at least {@link #COPY_SIMILARITY} of all their names.
     */
    static boolean copies(Table a, Table b) {
        Set<String> left = new HashSet<>();
        a.columns().forEach(c -> left.add(normalize(c.name())));
        Set<String> all = new HashSet<>(left);
        int shared = 0;
        for (Column c : b.columns()) {
            String name = normalize(c.name());
            if (left.contains(name)) {
                shared++;
            }
            all.add(name);
        }
        return shared >= 3 && shared >= COPY_SIMILARITY * all.size();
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
