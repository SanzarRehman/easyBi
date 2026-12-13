package com.easybi.ai.ask;

import com.easybi.dataset.DatasetApi.CalculatedFieldRequest;
import com.easybi.dataset.DatasetApi.DatasetRequest;
import com.easybi.dataset.DatasetApi.FieldRequest;
import com.easybi.dataset.DatasetApi.TableRequest;
import com.easybi.dataset.DatasetModel.CalculatedField;
import com.easybi.dataset.DatasetModel.Dataset;
import com.easybi.dataset.DatasetModel.DatasetField;
import com.easybi.dataset.DatasetModel.DatasetTable;
import com.easybi.dataset.DatasetModel.JoinColumn;
import com.easybi.dataset.DatasetModel.JoinType;
import com.easybi.dataset.DatasetResolver.Resolved;
import com.easybi.query.QueryDefinition;
import com.easybi.query.QueryDefinition.Dimension;
import com.easybi.query.QueryDefinition.Filter;
import com.easybi.query.QueryDefinition.HavingFilter;
import com.easybi.query.QueryDefinition.Measure;
import com.easybi.query.QueryDefinition.Modifier;
import com.easybi.query.QueryDefinition.Sort;
import com.easybi.query.QueryDefinition.TopN;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Folds a proposed dataset into an existing one, so the charts of one AI dashboard build share a dataset (as a Power
 * BI report shares one semantic model): cross-filters then reach every tile, and the library gets one dataset instead
 * of one per chart.
 *
 * <p>Only additions: the existing tables, fields and calculated fields stay as they are, so reports already saved on
 * the dataset keep their meaning (the query compiler joins only the tables a query needs, and an unused LEFT join
 * changes nothing). It merges only when both start from the same base table and every proposed join is a LEFT
 * equality join: a proposed join that matches an existing one (same parent, table, join type and columns) is that
 * table; any other is added below its parent. A proposed field on a column the dataset already has with the same
 * role, aggregation and format becomes that field; other fields are added, renamed when the name is taken. The
 * proposal's query is rewritten to the merged names ({@link #rename(QueryDefinition, Map)}).
 */
final class DatasetMerge {

    static final int MAX_ALIAS = 40;
    static final int MAX_NAME = 63;
    private static final Pattern REFERENCE = Pattern.compile("\\[([a-z][a-z0-9_]*)]");

    private DatasetMerge() {
    }

    /**
     * The merge result: the request that saves the merged dataset (the target's name and description), the renames
     * the proposal's query needs (proposed name to merged name; only names that change) and whether anything is
     * added (when not, the target already covers the proposal and can be reused as it is).
     */
    record Merged(DatasetRequest request, Map<String, String> renames, int addedTables, int addedFields) {
        boolean adds() {
            return addedTables > 0 || addedFields > 0;
        }
    }

    /**
     * Merges {@code proposal} into {@code target}. {@code reserved}: names a new field must not take (the calculated
     * fields of queries already saved on the target, which a dataset field of the same name would break). Empty when
     * they cannot be merged.
     */
    static Optional<Merged> merge(Dataset target, Resolved proposal, Collection<String> reserved) {
        if (proposal.tables().isEmpty() || target.tables().isEmpty()) {
            return Optional.empty();
        }
        DatasetTable proposedBase = proposal.tables().getFirst();
        if (!proposedBase.base() || proposedBase.tableId() != target.base().tableId()) {
            return Optional.empty();
        }
        // Tables: map each proposed alias to the target's alias, adding the joins the target lacks.
        List<TableRequest> tables = new ArrayList<>();
        target.tables().forEach(t -> tables.add(tableRequest(t)));
        Set<String> aliases = new HashSet<>();
        target.tables().forEach(t -> aliases.add(t.alias()));
        Map<String, String> aliasMap = new HashMap<>();
        aliasMap.put(proposedBase.alias(), target.base().alias());
        List<DatasetTable> pending = new ArrayList<>(proposal.tables().subList(1, proposal.tables().size()));
        List<DatasetTable> added = new ArrayList<>();
        while (!pending.isEmpty()) {
            DatasetTable next = pending.stream().filter(t -> aliasMap.containsKey(t.parentAlias())).findFirst()
                    .orElse(null);
            if (next == null) {
                return Optional.empty(); // a join to a table that is not in the proposal
            }
            pending.remove(next);
            if (next.joinType() != JoinType.LEFT || next.rangeJoin() || next.joinColumns().isEmpty()) {
                return Optional.empty();
            }
            String parent = aliasMap.get(next.parentAlias());
            Optional<DatasetTable> same = target.tables().stream().filter(t -> !t.base())
                    .filter(t -> t.parentAlias().equals(parent) && t.tableId() == next.tableId()
                            && t.joinType() == next.joinType() && !t.rangeJoin()
                            && sorted(t.joinColumns()).equals(sorted(next.joinColumns())))
                    .findFirst();
            if (same.isEmpty()) {
                same = added.stream().filter(t -> t.parentAlias().equals(parent) && t.tableId() == next.tableId()
                        && sorted(t.joinColumns()).equals(sorted(next.joinColumns()))).findFirst();
            }
            if (same.isPresent()) {
                aliasMap.put(next.alias(), same.get().alias());
                continue;
            }
            String alias = free(next.alias(), aliases, MAX_ALIAS);
            aliases.add(alias);
            aliasMap.put(next.alias(), alias);
            DatasetTable table = new DatasetTable(alias, next.tableId(), next.schema(), next.table(), next.active(),
                    parent, next.joinType(), next.cardinality(), next.relationship(), next.constraintName(),
                    next.joinColumns());
            added.add(table);
            tables.add(tableRequest(table));
        }
        // Fields: reuse a matching one, else add it under a free name.
        Set<String> names = new HashSet<>(reserved);
        target.fields().forEach(f -> names.add(f.name()));
        target.calculatedFields().forEach(f -> names.add(f.name()));
        List<FieldRequest> fields = new ArrayList<>();
        target.fields().forEach(f -> fields.add(fieldRequest(f, f.name(), f.tableAlias())));
        Map<String, String> renames = new LinkedHashMap<>();
        int addedFields = 0;
        for (DatasetField f : proposal.fields()) {
            String alias = aliasMap.get(f.tableAlias());
            if (alias == null) {
                return Optional.empty();
            }
            Optional<DatasetField> match = target.fields().stream()
                    .filter(t -> t.tableAlias().equals(alias) && t.column().equals(f.column()) && sameUse(t, f))
                    .min((a, b) -> Boolean.compare(!a.name().equals(f.name()), !b.name().equals(f.name())));
            if (match.isPresent()) {
                rename(renames, f.name(), match.get().name());
                continue;
            }
            Optional<FieldRequest> addedMatch = fields.subList(target.fields().size(), fields.size()).stream()
                    .filter(t -> t.tableAlias().equals(alias) && t.column().equals(f.column())
                            && t.role() == f.role() && t.aggregation() == f.aggregation()
                            && t.format() == f.format())
                    .findFirst();
            if (addedMatch.isPresent()) {
                rename(renames, f.name(), addedMatch.get().name());
                continue;
            }
            String name = free(f.name(), names, MAX_NAME);
            names.add(name);
            rename(renames, f.name(), name);
            fields.add(fieldRequest(f, name, alias));
            addedFields++;
        }
        // Calculated fields: first their merged names, then their formulas with every rename applied.
        List<CalculatedFieldRequest> calculated = new ArrayList<>();
        target.calculatedFields().forEach(c -> calculated.add(calculatedRequest(c, c.name(), c.expression())));
        Map<String, CalculatedField> toAdd = new LinkedHashMap<>();
        Map<CalculatedField, CalculatedField> kept = new LinkedHashMap<>();
        for (CalculatedField c : proposal.calculatedFields()) {
            Optional<CalculatedField> existing = target.calculatedField(c.name());
            if (existing.isPresent() && sameCalculation(existing.get(), c, renames)) {
                kept.put(c, existing.get());
                continue;
            }
            String name = free(c.name(), names, MAX_NAME);
            names.add(name);
            rename(renames, c.name(), name);
            toAdd.put(name, c);
        }
        for (Map.Entry<CalculatedField, CalculatedField> k : kept.entrySet()) {
            // a kept formula may refer to a calculated field renamed after it was compared
            if (!normalize(rewrite(k.getKey().expression(), renames)).equals(normalize(k.getValue().expression()))) {
                return Optional.empty();
            }
        }
        toAdd.forEach((name, c) -> calculated.add(calculatedRequest(c, name, rewrite(c.expression(), renames))));
        addedFields += toAdd.size();
        DatasetRequest request = new DatasetRequest(target.workspaceId(), target.name(), target.description(),
                tables, fields, calculated);
        return Optional.of(new Merged(request, Map.copyOf(renames), added.size(), addedFields));
    }

    private static void rename(Map<String, String> renames, String from, String to) {
        if (!from.equals(to)) {
            renames.put(from, to);
        }
    }

    /** Whether a field is used the same way: role, default aggregation and format (a chart reads them). */
    private static boolean sameUse(DatasetField a, DatasetField b) {
        return a.role() == b.role() && a.aggregation() == b.aggregation() && a.format() == b.format();
    }

    private static boolean sameCalculation(CalculatedField existing, CalculatedField proposed,
                                           Map<String, String> renames) {
        return existing.role() == proposed.role() && existing.aggregation() == proposed.aggregation()
                && Objects.equals(existing.format(), proposed.format())
                && normalize(existing.expression()).equals(normalize(rewrite(proposed.expression(), renames)));
    }

    private static String normalize(String expression) {
        return expression == null ? "" : expression.replaceAll("\\s+", " ").trim();
    }

    /** {@code name}, or {@code name_2}, {@code name_3} … when taken, within {@code max} characters. */
    static String free(String name, Set<String> taken, int max) {
        String base = name.length() > max ? name.substring(0, max) : name;
        if (!taken.contains(base)) {
            return base;
        }
        for (int n = 2; ; n++) {
            String suffix = "_" + n;
            String stem = base.length() + suffix.length() > max ? base.substring(0, max - suffix.length()) : base;
            if (!taken.contains(stem + suffix)) {
                return stem + suffix;
            }
        }
    }

    private static List<String> sorted(List<JoinColumn> columns) {
        return columns.stream().map(c -> c.parentColumn() + "=" + c.childColumn()).sorted().toList();
    }

    private static TableRequest tableRequest(DatasetTable t) {
        return new TableRequest(t.alias(), t.tableId(), t.parentAlias(), t.joinType(), t.cardinality(),
                t.joinColumns(), t.rangeConditions());
    }

    private static FieldRequest fieldRequest(DatasetField f, String name, String alias) {
        return new FieldRequest(name, alias, f.column(), f.label(), f.description(), f.role(), f.aggregation(),
                f.format());
    }

    private static CalculatedFieldRequest calculatedRequest(CalculatedField c, String name, String expression) {
        return new CalculatedFieldRequest(name, c.label(), c.description(), expression, c.role(), c.aggregation(),
                c.format());
    }

    // ---- query rewriting --------------------------------------------------------------------------------------

    /** A formula with its {@code [name]} references renamed. */
    static String rewrite(String expression, Map<String, String> renames) {
        if (expression == null || renames.isEmpty()) {
            return expression;
        }
        Matcher m = REFERENCE.matcher(expression);
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            String to = renames.getOrDefault(m.group(1), m.group(1));
            m.appendReplacement(out, Matcher.quoteReplacement("[" + to + "]"));
        }
        m.appendTail(out);
        return out.toString();
    }

    /**
     * The query with every field reference renamed: dimensions, measures, filters, HAVING, top N, sort, modifiers
     * and the formulas of its calculated fields. Result column names ({@code amount__sum}, {@code date__month}) follow
     * their field. A calculated field of the query itself keeps its name (the dataset's names are what change).
     */
    static QueryDefinition rename(QueryDefinition q, Map<String, String> renames) {
        if (renames.isEmpty()) {
            return q;
        }
        Set<String> own = new HashSet<>();
        q.calculatedFields().forEach(c -> own.add(c.name()));
        Map<String, String> map = new HashMap<>(renames);
        own.forEach(map::remove);
        java.util.function.UnaryOperator<String> r = s -> column(s, map);
        List<Dimension> dimensions = q.dimensions().stream()
                .map(d -> new Dimension(r.apply(d.field()), d.timeGrain())).toList();
        List<Measure> measures = q.measures().stream().map(m -> new Measure(r.apply(m.field()), m.aggregation(),
                m.modifier() == null ? null : new Modifier(m.modifier().type(), r.apply(m.modifier().along()),
                        m.modifier().partitionBy().stream().map(r).toList(), m.modifier().periods(),
                        m.modifier().direction()))).toList();
        List<Filter> filters = q.filters().stream()
                .map(f -> new Filter(r.apply(f.field()), f.operator(), f.values())).toList();
        List<Sort> sort = q.sort().stream().map(s -> new Sort(r.apply(s.field()), s.direction())).toList();
        List<HavingFilter> having = q.having().stream()
                .map(h -> new HavingFilter(r.apply(h.field()), h.aggregation(), h.operator(), h.values())).toList();
        TopN topN = q.topN() == null ? null : new TopN(r.apply(q.topN().field()), q.topN().aggregation(),
                q.topN().n(), q.topN().direction(), q.topN().partitionBy().stream().map(r).toList(),
                q.topN().others());
        List<QueryDefinition.CalculatedField> calculated = q.calculatedFields().stream()
                .map(c -> new QueryDefinition.CalculatedField(c.name(), rewrite(c.expression(), map), c.label(),
                        c.format())).toList();
        return new QueryDefinition(q.datasetId(), dimensions, measures, filters, sort, q.limit(), calculated,
                having, topN);
    }

    /** A field name, or a result column named after one ({@code field__suffix}, the longest renamed field first). */
    static String column(String name, Map<String, String> renames) {
        if (name == null) {
            return null;
        }
        String to = renames.get(name);
        if (to != null) {
            return to;
        }
        String best = null;
        for (String from : renames.keySet()) {
            if (name.startsWith(from + "__") && (best == null || from.length() > best.length())) {
                best = from;
            }
        }
        return best == null ? name : renames.get(best) + name.substring(best.length());
    }
}
