package com.easybi.dataset;

import com.easybi.common.ApiError;
import com.easybi.common.ApiErrorsException;
import com.easybi.common.ApiException;
import com.easybi.dataset.DatasetApi.CalculatedFieldRequest;
import com.easybi.dataset.CatalogLookup.ColumnInfo;
import com.easybi.dataset.CatalogLookup.Relationship;
import com.easybi.dataset.CatalogLookup.TableInfo;
import com.easybi.dataset.DatasetApi.DatasetRequest;
import com.easybi.dataset.DatasetApi.FieldRequest;
import com.easybi.dataset.DatasetApi.TableRequest;
import com.easybi.dataset.DatasetModel.Aggregation;
import com.easybi.dataset.DatasetModel.CalculatedField;
import com.easybi.dataset.DatasetModel.Cardinality;
import com.easybi.dataset.DatasetModel.DataKind;
import com.easybi.dataset.DatasetModel.Dataset;
import com.easybi.dataset.DatasetModel.DatasetField;
import com.easybi.dataset.DatasetModel.DatasetTable;
import com.easybi.dataset.DatasetModel.FieldFormat;
import com.easybi.dataset.DatasetModel.FieldRole;
import com.easybi.dataset.DatasetModel.Hierarchy;
import com.easybi.dataset.DatasetModel.JoinColumn;
import com.easybi.dataset.DatasetModel.JoinType;
import com.easybi.dataset.DatasetModel.RangeCondition;
import com.easybi.dataset.FieldSuggester.Suggestion;
import com.easybi.query.QueryCompiler;
import com.easybi.query.QueryCompiler.FormulaInfo;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * Checks a dataset request against the catalog and resolves it into the model the query engine trusts: tables
 * exist and are active, joins form a tree rooted at the base table and follow a foreign key unless the author
 * declared them explicitly, columns exist, names are unique, and aggregations fit the column types.
 */
@Component
public class DatasetResolver {

    static final int MAX_TABLES = 30;
    static final int MAX_FIELDS = 1000;
    static final int MAX_CALCULATED = 200;
    private static final Pattern ALIAS = Pattern.compile("[a-z][a-z0-9_]{0,39}");

    public record Resolved(List<DatasetTable> tables, List<DatasetField> fields, List<String> warnings,
                           List<CalculatedField> calculatedFields, List<Hierarchy> hierarchies) {
        public Resolved {
            hierarchies = hierarchies == null ? List.of() : List.copyOf(hierarchies);
        }

        public Resolved(List<DatasetTable> tables, List<DatasetField> fields, List<String> warnings,
                        List<CalculatedField> calculatedFields) {
            this(tables, fields, warnings, calculatedFields, List.of());
        }

        public Resolved(List<DatasetTable> tables, List<DatasetField> fields, List<String> warnings) {
            this(tables, fields, warnings, List.of(), List.of());
        }
    }

    private final CatalogLookup catalog;
    private final TableSizeProbe sizes;
    private final long crossJoinMaxRows;

    public DatasetResolver(CatalogLookup catalog, TableSizeProbe sizes,
                           @Value("${easybi.dataset.cross-join-max-rows:1000}") long crossJoinMaxRows) {
        this.catalog = catalog;
        this.sizes = sizes;
        this.crossJoinMaxRows = crossJoinMaxRows;
    }

    public Resolved resolve(DatasetRequest request) {
        return resolve(request, List.of());
    }

    /**
     * Resolves a request; when it carries no {@code calculatedFields} (null), {@code current} are kept and checked
     * against the new fields.
     */
    public Resolved resolve(DatasetRequest request, List<CalculatedField> current) {
        return resolve(request, current, List.of());
    }

    /**
     * Resolves a request; {@code currentCalculated} and {@code currentHierarchies} are kept when the request carries
     * none (null). Kept hierarchies whose fields are gone are dropped with a warning; requested ones must check.
     */
    public Resolved resolve(DatasetRequest request, List<CalculatedField> current, List<Hierarchy> currentHierarchies) {
        validateText(request);
        List<TableRequest> tableRequests = request.tables() == null ? List.of() : request.tables();
        if (tableRequests.isEmpty()) {
            throw bad("Choose the base table of the dataset");
        }
        if (tableRequests.size() > MAX_TABLES) {
            throw bad("A dataset can join at most " + MAX_TABLES + " tables");
        }
        Map<String, TableInfo> infos = new LinkedHashMap<>();
        List<DatasetTable> tables = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        for (int i = 0; i < tableRequests.size(); i++) {
            TableRequest t = tableRequests.get(i);
            if (t == null || t.tableId() == null) {
                throw bad("Every dataset table needs a tableId");
            }
            TableInfo info = catalog.table(t.tableId()).filter(TableInfo::active)
                    .orElseThrow(() -> bad("Table " + t.tableId() + " does not exist in the source catalog"));
            String alias = alias(t.alias(), info.name(), infos.keySet());
            boolean base = i == 0;
            if (!base) {
                TableInfo first = infos.values().iterator().next();
                if (!first.sourceId().equals(info.sourceId())
                        && !(catalog.managedStore(first.sourceId()) && catalog.managedStore(info.sourceId()))) {
                    throw bad("All tables of a dataset must come from the same data source (imported and copied "
                            + "tables can be mixed): " + qualified(first)
                            + " is in '" + first.sourceId() + "', " + qualified(info) + " in '" + info.sourceId()
                            + "'");
                }
            }
            if (base && t.parentAlias() != null) {
                throw bad("The first table is the base table and cannot join to another table");
            }
            if (!base && (t.parentAlias() == null || !infos.containsKey(t.parentAlias()))) {
                throw bad("Table '" + alias + "' must join to a table listed before it (parentAlias)");
            }
            infos.put(alias, info);
            tables.add(base ? new DatasetTable(alias, info.id(), info.schema(), info.name(), true, null, null, null,
                    null, null, List.of())
                    : join(t, alias, infos.get(t.parentAlias()), info, warnings));
        }
        checkFullJoins(tables, infos.values().iterator().next());
        List<DatasetField> fields = request.fields() == null ? defaultFields(tables, infos)
                : fields(request.fields(), infos);
        List<CalculatedFieldRequest> calculated = request.calculatedFields() != null ? request.calculatedFields()
                : current.stream().map(c -> new CalculatedFieldRequest(c.name(), c.label(), c.description(),
                        c.expression(), c.role(), c.aggregation(), c.format())).toList();
        List<CalculatedField> calculatedFields = calculated(calculated, tables, fields);
        List<Hierarchy> hierarchies = request.hierarchies() != null
                ? Hierarchies.validate(request.hierarchies(), fields, calculatedFields)
                : Hierarchies.keep(currentHierarchies, fields, calculatedFields, warnings);
        return new Resolved(tables, fields, warnings, calculatedFields, hierarchies);
    }

    // ---- calculated fields ----------------------------------------------------------------------------------------

    /** Checks names and formulas, then fills in role, aggregation, format and label from each formula's type. */
    private static List<CalculatedField> calculated(List<CalculatedFieldRequest> requests, List<DatasetTable> tables,
                                                    List<DatasetField> fields) {
        if (requests.isEmpty()) {
            return List.of();
        }
        if (requests.size() > MAX_CALCULATED) {
            throw invalid("TOO_MANY_ITEMS", "A dataset can have at most " + MAX_CALCULATED + " calculated fields",
                    "calculatedFields");
        }
        Set<String> names = new HashSet<>();
        fields.forEach(f -> names.add(f.name()));
        List<CalculatedField> drafts = new ArrayList<>();
        for (int i = 0; i < requests.size(); i++) {
            CalculatedFieldRequest r = requests.get(i);
            String path = "calculatedFields[" + i + "]";
            if (r == null || r.name() == null || !FieldSuggester.FIELD_NAME.matcher(r.name()).matches()) {
                throw invalid("INVALID_NAME", "A calculated field needs a name that starts with a letter and uses only "
                        + "a-z, 0-9 and _ (max 63)", path + ".name");
            }
            if (!names.add(r.name())) {
                throw invalid("NAME_CONFLICT", "Two fields are named '" + r.name() + "'; give the calculated field "
                        + "another name", path + ".name");
            }
            if (r.expression() == null || r.expression().isBlank()) {
                throw invalid("EMPTY_FORMULA", "Calculated field '" + r.name() + "' needs a formula",
                        path + ".expression");
            }
            if (r.label() != null && r.label().trim().length() > 200
                    || r.description() != null && r.description().length() > 2000) {
                throw invalid("INVALID_NAME", "The label or description of field '" + r.name() + "' is too long",
                        path);
            }
            drafts.add(new CalculatedField(r.name(), r.label(), r.description(), r.expression().trim(), r.role(),
                    r.aggregation(), r.format()));
        }
        Dataset probe = new Dataset(0, 0, "check", null, DatasetModel.Status.DRAFT, 0, tables, fields, null, null,
                null, null, null, null, drafts);
        List<CalculatedField> result = new ArrayList<>();
        for (int i = 0; i < drafts.size(); i++) {
            CalculatedField c = drafts.get(i);
            String path = "calculatedFields[" + i + "]";
            FormulaInfo info;
            try {
                info = QueryCompiler.describe(probe, null, c.name());
            } catch (ApiErrorsException e) {
                throw e.withPath(path + ".expression");
            }
            result.add(complete(c, info, path));
        }
        return result;
    }

    private static CalculatedField complete(CalculatedField c, FormulaInfo info, String path) {
        DataKind type = info.dataType();
        FieldRole role;
        Aggregation aggregation;
        if (info.aggregate()) {
            if (c.role() == FieldRole.DIMENSION) {
                throw invalid("AGGREGATE_AS_DIMENSION", "'" + c.name() + "' is an aggregate formula, so it can only "
                        + "be a measure", path + ".role");
            }
            if (c.aggregation() != null && c.aggregation() != Aggregation.NONE) {
                throw invalid("INVALID_AGGREGATION", "'" + c.name() + "' is an aggregate formula; its aggregation "
                        + "must be NONE", path + ".aggregation");
            }
            role = FieldRole.MEASURE;
            aggregation = Aggregation.NONE;
        } else {
            role = c.role() != null ? c.role() : type == DataKind.NUMBER ? FieldRole.MEASURE : FieldRole.DIMENSION;
            aggregation = c.aggregation() != null ? c.aggregation()
                    : role == FieldRole.DIMENSION ? Aggregation.NONE
                    : type == DataKind.NUMBER ? Aggregation.SUM : Aggregation.COUNT;
            if (role == FieldRole.DIMENSION && aggregation != Aggregation.NONE) {
                throw invalid("INVALID_AGGREGATION", "Field '" + c.name() + "' is a dimension, so its default "
                        + "aggregation must be NONE", path + ".aggregation");
            }
            if (role == FieldRole.MEASURE) {
                try {
                    checkAggregation(c.name(), aggregation == Aggregation.NONE ? null : aggregation, type);
                } catch (ApiException e) {
                    throw invalid("INVALID_AGGREGATION", aggregation == Aggregation.NONE ? "Measure '" + c.name()
                            + "' needs a default aggregation" : e.getMessage(), path + ".aggregation");
                }
            }
        }
        FieldFormat format = c.format() != null ? c.format() : switch (type) {
            case NUMBER -> FieldFormat.NUMBER;
            case DATE, TIMESTAMP -> FieldFormat.DATE;
            case TEXT, BOOLEAN -> FieldFormat.TEXT;
        };
        String label = c.label() == null || c.label().isBlank() ? FieldSuggester.label(c.name()) : c.label().trim();
        return new CalculatedField(c.name(), label, blankToNull(c.description()), c.expression(), role, aggregation,
                format);
    }

    private static ApiErrorsException invalid(String code, String message, String path) {
        return new ApiErrorsException(HttpStatus.BAD_REQUEST, new ApiError(code, message, path, null, null, null));
    }

    private DatasetTable join(TableRequest t, String alias, TableInfo parent, TableInfo child, List<String> warnings) {
        List<JoinColumn> columns = t.joinColumns() == null ? List.of() : t.joinColumns();
        List<RangeCondition> ranges = t.rangeConditions() == null ? List.of() : t.rangeConditions();
        if (t.joinType() == JoinType.CROSS) {
            return cross(t, alias, child, columns, ranges, warnings);
        }
        if (!ranges.isEmpty()) {
            return rangeJoin(t, alias, parent, child, columns, ranges, warnings);
        }
        List<Relationship> candidates = catalog.relationships(parent.id()).stream()
                .filter(r -> r.otherTableId() == child.id()).toList();
        Relationship fk;
        if (columns.isEmpty()) {
            if (candidates.isEmpty()) {
                throw bad("No foreign key links " + qualified(parent) + " and " + qualified(child)
                        + ". Give the join columns, join type and cardinality to join them explicitly.");
            }
            if (candidates.size() > 1) {
                throw bad(qualified(parent) + " and " + qualified(child) + " are linked by more than one foreign key ("
                        + String.join(", ", candidates.stream().map(Relationship::constraintName).toList())
                        + "); choose the join columns");
            }
            fk = candidates.getFirst();
            columns = fk.joinColumns();
        } else {
            List<JoinColumn> requested = columns;
            fk = candidates.stream().filter(r -> r.joinColumns().equals(requested)).findFirst().orElse(null);
        }
        checkJoinColumns(columns, parent, child);
        if (fk == null) {
            if (t.cardinality() == null || t.joinType() == null) {
                throw bad("The join of '" + alias + "' follows no foreign key; declare its join type and cardinality");
            }
            warnings.add("The join of '" + alias + "' was declared by hand (no foreign key). Check that its columns "
                    + "really match and that the cardinality " + t.cardinality() + " is right.");
            return new DatasetTable(alias, child.id(), child.schema(), child.name(), true, t.parentAlias(),
                    t.joinType(), t.cardinality(), DatasetModel.Relationship.MANUAL, null, columns);
        }
        Cardinality cardinality = t.cardinality() == null ? fk.cardinality() : t.cardinality();
        if (cardinality == Cardinality.ONE_TO_MANY) {
            warnings.add("'" + alias + "' joins one-to-many: when its fields are used, measures from '"
                    + t.parentAlias() + "' repeat once per '" + alias + "' row. EasyBi warns on such queries.");
        }
        return new DatasetTable(alias, child.id(), child.schema(), child.name(), true, t.parentAlias(),
                t.joinType() == null ? JoinType.LEFT : t.joinType(), cardinality,
                DatasetModel.Relationship.FOREIGN_KEY, fk.constraintName(), columns);
    }

    private static void checkJoinColumns(List<JoinColumn> columns, TableInfo parent, TableInfo child) {
        for (JoinColumn c : columns) {
            if (c == null || c.parentColumn() == null || c.childColumn() == null) {
                throw bad("Join columns need both a parentColumn and a childColumn");
            }
            ColumnInfo p = parent.column(c.parentColumn()).orElseThrow(() ->
                    bad(qualified(parent) + " has no column '" + c.parentColumn() + "'"));
            ColumnInfo ch = child.column(c.childColumn()).orElseThrow(() ->
                    bad(qualified(child) + " has no column '" + c.childColumn() + "'"));
            if (DataKind.of(p.dataType()) != DataKind.of(ch.dataType())) {
                throw bad("Cannot join " + p.name() + " (" + p.dataType() + ") to " + ch.name() + " ("
                        + ch.dataType() + "): the types differ");
            }
        }
    }

    /**
     * A join with range conditions (and optionally key columns): always MANUAL, INNER or LEFT. How many child rows
     * match a parent row cannot be known, so the cardinality defaults to MANY_TO_ONE (the intent of a validity
     * period) and queries warn whenever measures of the parent side may repeat.
     */
    private static DatasetTable rangeJoin(TableRequest t, String alias, TableInfo parent, TableInfo child,
                                          List<JoinColumn> columns, List<RangeCondition> ranges,
                                          List<String> warnings) {
        if (t.joinType() != JoinType.INNER && t.joinType() != JoinType.LEFT) {
            throw bad("The join of '" + alias + "' has range conditions, so its join type must be INNER or LEFT"
                    + (t.joinType() == null ? "" : " (not " + t.joinType() + ")"));
        }
        checkJoinColumns(columns, parent, child);
        List<RangeCondition> checked = RangeConditions.check(alias, parent, child, ranges);
        Cardinality cardinality = t.cardinality() == null ? Cardinality.MANY_TO_ONE : t.cardinality();
        DatasetTable table = new DatasetTable(alias, child.id(), child.schema(), child.name(), true, t.parentAlias(),
                t.joinType(), cardinality, DatasetModel.Relationship.MANUAL, null, columns, checked);
        warnings.add("The join of '" + alias + "' uses range conditions (" + String.join("; ",
                RangeConditions.describe(table)) + "). EasyBI cannot tell how many '" + alias + "' rows match each '"
                + t.parentAlias() + "' row: make sure the ranges do not overlap. Queries warn when measures of '"
                + t.parentAlias() + "' may be repeated.");
        return table;
    }

    /** A CROSS join: no conditions, and only a table of at most {@code crossJoinMaxRows} rows. */
    private DatasetTable cross(TableRequest t, String alias, TableInfo child, List<JoinColumn> columns,
                               List<RangeCondition> ranges, List<String> warnings) {
        if (!columns.isEmpty() || !ranges.isEmpty()) {
            throw bad("'" + alias + "' is CROSS joined: a CROSS join pairs every row with every row, so it takes no "
                    + "joinColumns or rangeConditions");
        }
        Long estimate = child.rowEstimate();
        boolean estimated = estimate != null && estimate > 0;
        long rows = estimated ? estimate : sizes.rowsUpTo(child, crossJoinMaxRows);
        if (rows > crossJoinMaxRows) {
            throw bad("'" + alias + "' (" + qualified(child) + ") has " + (estimated ? "about " + rows : "more than "
                    + crossJoinMaxRows) + " rows. A CROSS join is only allowed for tables of at most "
                    + crossJoinMaxRows + " rows (easybi.dataset.cross-join-max-rows).");
        }
        warnings.add("'" + alias + "' is CROSS joined: every '" + t.parentAlias() + "' row repeats once per '"
                + alias + "' row (" + (estimated ? "about " : "") + rows + " rows). EasyBi warns when measures may "
                + "be overstated.");
        return new DatasetTable(alias, child.id(), child.schema(), child.name(), true, t.parentAlias(),
                JoinType.CROSS, t.cardinality() == null ? Cardinality.ONE_TO_MANY : t.cardinality(),
                DatasetModel.Relationship.MANUAL, null, List.of(), List.of());
    }

    /**
     * FULL joins: a FULL-joined table must be a leaf (each side is filtered by its own row policy before the join,
     * which only works for a single table on the outer side), and the source engine must support FULL OUTER JOIN.
     */
    private void checkFullJoins(List<DatasetTable> tables, TableInfo base) {
        Set<String> full = new HashSet<>();
        tables.stream().filter(t -> t.joinType() == JoinType.FULL).forEach(t -> full.add(t.alias()));
        if (full.isEmpty()) {
            return;
        }
        for (DatasetTable t : tables) {
            if (t.parentAlias() != null && full.contains(t.parentAlias())) {
                throw bad("'" + t.parentAlias() + "' is FULL OUTER joined, so no table can join to it ('" + t.alias()
                        + "' does). Join '" + t.alias() + "' to another table, or use a LEFT join for '"
                        + t.parentAlias() + "'.");
            }
        }
        if (!catalog.dialect(base.sourceId()).supportsFullOuterJoin()) {
            throw bad("The source of this dataset (MySQL or MariaDB) has no FULL OUTER JOIN; use LEFT joins instead");
        }
    }

    private List<DatasetField> fields(List<FieldRequest> requests, Map<String, TableInfo> infos) {
        if (requests.isEmpty()) {
            throw bad("A dataset needs at least one field");
        }
        if (requests.size() > MAX_FIELDS) {
            throw bad("A dataset can have at most " + MAX_FIELDS + " fields");
        }
        // First pass: check every field and reserve the names the author gave, so a derived name never takes one.
        List<ColumnInfo> columns = new ArrayList<>();
        Map<String, FieldRequest> named = new HashMap<>();
        for (FieldRequest f : requests) {
            if (f == null || f.tableAlias() == null || f.column() == null) {
                throw bad("Every field needs a tableAlias and a column");
            }
            TableInfo info = infos.get(f.tableAlias());
            if (info == null) {
                throw bad("Field on unknown table alias '" + shorten(f.tableAlias()) + "'");
            }
            columns.add(info.column(f.column()).orElseThrow(() ->
                    bad(qualified(info) + " has no column '" + shorten(f.column()) + "'")));
            if (!given(f)) {
                continue;
            }
            if (!FieldSuggester.FIELD_NAME.matcher(f.name()).matches()) {
                throw bad("Field name '" + shorten(f.name()) + "' must start with a letter and use only a-z, 0-9 "
                        + "and _ (max 63)");
            }
            FieldRequest first = named.putIfAbsent(f.name(), f);
            if (first != null) {
                throw bad("Two fields are named '" + f.name() + "': " + source(first, infos) + " and "
                        + source(f, infos) + "; give them different names");
            }
        }
        // Second pass: fields without a name get one from their column, made unique as for default fields.
        String baseAlias = infos.keySet().iterator().next();
        Set<String> taken = new HashSet<>(named.keySet());
        List<DatasetField> fields = new ArrayList<>();
        for (int i = 0; i < requests.size(); i++) {
            FieldRequest f = requests.get(i);
            ColumnInfo column = columns.get(i);
            boolean base = f.tableAlias().equals(baseAlias);
            String name = given(f) ? f.name()
                    : uniqueName(FieldSuggester.fieldName(column.name()), f.tableAlias(), base, taken);
            fields.add(field(name, f, column, infos.get(f.tableAlias()),
                    defaultLabel(column.name(), name, f.tableAlias(), base)));
        }
        return fields;
    }

    /** The column as words; prefixed with the table alias when a joined table's field had to be renamed. */
    private static String defaultLabel(String column, String name, String alias, boolean base) {
        String label = FieldSuggester.label(column);
        return base || name.equals(FieldSuggester.fieldName(column)) ? label : FieldSuggester.label(alias) + " " + label;
    }

    private static boolean given(FieldRequest f) {
        return f.name() != null && !f.name().isBlank();
    }

    /** {@code alias.column (schema.table)}, to tell the author which fields clash. */
    private static String source(FieldRequest f, Map<String, TableInfo> infos) {
        return f.tableAlias() + "." + shorten(f.column()) + " (" + qualified(infos.get(f.tableAlias())) + ")";
    }

    private static DatasetField field(String name, FieldRequest f, ColumnInfo column, TableInfo info,
                                      String defaultLabel) {
        Suggestion s = FieldSuggester.suggest(column.name(), column.dataType(), info.keyColumns());
        FieldRole role = f.role() == null ? s.role() : f.role();
        Aggregation aggregation = f.aggregation() != null ? f.aggregation()
                : role == s.role() ? s.aggregation() : role == FieldRole.MEASURE ? Aggregation.COUNT : Aggregation.NONE;
        DataKind kind = DataKind.of(column.dataType());
        if (role == FieldRole.DIMENSION && aggregation != Aggregation.NONE) {
            throw bad("Field '" + name + "' is a dimension, so its default aggregation must be NONE");
        }
        if (role == FieldRole.MEASURE) {
            if (aggregation == Aggregation.NONE) {
                throw bad("Measure '" + name + "' needs a default aggregation");
            }
            checkAggregation(name, aggregation, kind);
        }
        String label = f.label() == null || f.label().isBlank() ? defaultLabel : f.label().trim();
        if (label.length() > 200 || f.description() != null && f.description().length() > 2000) {
            throw bad("The label or description of field '" + name + "' is too long");
        }
        return new DatasetField(name, f.tableAlias(), column.name(), label, blankToNull(f.description()), role,
                aggregation, f.format() == null ? s.format() : f.format(), column.dataType());
    }

    /** SUM and AVG need numbers; MIN and MAX anything ordered; COUNT and COUNT_DISTINCT work on every type. */
    public static void checkAggregation(String field, Aggregation aggregation, DataKind kind) {
        if (aggregation == null) {
            throw bad("Field '" + field + "' needs an aggregation");
        }
        boolean ok = switch (aggregation) {
            case SUM, AVG -> kind == DataKind.NUMBER;
            case MIN, MAX -> kind != DataKind.BOOLEAN;
            case COUNT, COUNT_DISTINCT -> true;
            case NONE -> false;
        };
        if (!ok) {
            throw bad(aggregation + " cannot be applied to field '" + field + "' (" + kind.name().toLowerCase()
                    + ")");
        }
    }

    /** Every column of every table, except a joined table's own join columns (they repeat the parent's key). */
    private static List<DatasetField> defaultFields(List<DatasetTable> tables, Map<String, TableInfo> infos) {
        List<DatasetField> fields = new ArrayList<>();
        Set<String> names = new HashSet<>();
        for (DatasetTable table : tables) {
            TableInfo info = infos.get(table.alias());
            Set<String> skip = new HashSet<>();
            table.joinColumns().forEach(c -> skip.add(c.childColumn()));
            for (ColumnInfo column : info.columns()) {
                if (skip.contains(column.name()) || fields.size() >= MAX_FIELDS) {
                    continue;
                }
                String name = uniqueName(FieldSuggester.fieldName(column.name()), table.alias(), table.base(), names);
                Suggestion s = FieldSuggester.suggest(column.name(), column.dataType(), info.keyColumns());
                String label = defaultLabel(column.name(), name, table.alias(), table.base());
                fields.add(new DatasetField(name, table.alias(), column.name(), label, null, s.role(),
                        s.aggregation(), s.format(), column.dataType()));
            }
        }
        if (fields.isEmpty()) {
            throw bad("The chosen tables have no columns to expose");
        }
        return fields;
    }

    /**
     * {@code name}, or for a joined table {@code alias_name}, then with {@code _2}, {@code _3}... until it is free;
     * the result is added to {@code taken}.
     */
    private static String uniqueName(String name, String alias, boolean base, Set<String> taken) {
        String candidate = name;
        if (taken.contains(candidate) && !base) {
            candidate = FieldSuggester.fieldName(alias + "_" + name);
        }
        int n = 2;
        String stem = candidate.length() > 58 ? candidate.substring(0, 58) : candidate;
        while (taken.contains(candidate)) {
            candidate = stem + "_" + n++;
        }
        taken.add(candidate);
        return candidate;
    }

    private static String alias(String requested, String tableName, Set<String> taken) {
        if (requested != null && !requested.isBlank()) {
            if (!ALIAS.matcher(requested).matches()) {
                throw bad("Table alias '" + shorten(requested) + "' must start with a letter and use only a-z, 0-9 "
                        + "and _ (max 40)");
            }
            if (taken.contains(requested)) {
                throw bad("Two tables use the alias '" + requested + "'");
            }
            return requested;
        }
        String alias = FieldSuggester.alias(tableName);
        String stem = alias.length() > 36 ? alias.substring(0, 36) : alias;
        int n = 2;
        while (taken.contains(alias)) {
            alias = stem + "_" + n++;
        }
        return alias;
    }

    private static void validateText(DatasetRequest request) {
        if (request.name() == null || request.name().isBlank() || request.name().trim().length() > 120) {
            throw bad("A dataset needs a name of at most 120 characters");
        }
        if (request.description() != null && request.description().length() > 2000) {
            throw bad("The description is too long (max 2000 characters)");
        }
    }

    private static String qualified(TableInfo info) {
        return info.schema() + "." + info.name();
    }

    public static String shorten(String value) {
        return value.length() > 80 ? value.substring(0, 80) + "…" : value;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static ApiException bad(String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, message);
    }
}
