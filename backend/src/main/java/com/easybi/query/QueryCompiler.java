package com.easybi.query;

import com.easybi.access.AccessPlanner;
import com.easybi.access.AccessPlanner.PlannedColumn;
import com.easybi.access.AccessPlanner.RowFilter;
import com.easybi.access.AccessPlanner.TableAccessPlan;
import com.easybi.access.SecuredQueryBuilder;
import com.easybi.common.ApiError;
import com.easybi.common.ApiErrorsException;
import com.easybi.common.ApiException;
import com.easybi.connector.dialect.PostgresDialect;
import com.easybi.connector.dialect.SqlDialect;
import com.easybi.dataset.DatasetModel.Aggregation;
import com.easybi.dataset.DatasetModel.Cardinality;
import com.easybi.dataset.DatasetModel.DataKind;
import com.easybi.dataset.DatasetModel.Dataset;
import com.easybi.dataset.DatasetModel.DatasetField;
import com.easybi.dataset.DatasetModel.DatasetTable;
import com.easybi.dataset.DatasetModel.FieldFormat;
import com.easybi.dataset.DatasetModel.FieldRole;
import com.easybi.dataset.DatasetModel.JoinColumn;
import com.easybi.dataset.DatasetModel.JoinType;
import com.easybi.dataset.DatasetModel.RangeCondition;
import com.easybi.dataset.DatasetResolver;
import com.easybi.query.AnalyticStatement.Source;
import com.easybi.query.QueryDefinition.CalculatedField;
import com.easybi.query.QueryDefinition.Dimension;
import com.easybi.query.QueryDefinition.Filter;
import com.easybi.query.QueryDefinition.HavingFilter;
import com.easybi.query.QueryDefinition.Measure;
import com.easybi.query.QueryDefinition.Modifier;
import com.easybi.query.QueryDefinition.ModifierType;
import com.easybi.query.QueryDefinition.Operator;
import com.easybi.query.QueryDefinition.Sort;
import com.easybi.query.QueryDefinition.TimeGrain;
import com.easybi.query.QueryDefinition.TopDirection;
import com.easybi.query.QueryDefinition.TopN;
import com.easybi.query.formula.FormulaCompiler;
import com.easybi.query.formula.FormulaCompiler.Ref;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.IntFunction;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;

/**
 * Compiles a {@link QueryDefinition} against a dataset into one parameterized, read-only SELECT, with the caller's
 * access plan of every table applied. Pure: no database access, so every rule here is unit-tested.
 *
 * <p>Rules that keep the result correct and governed:
 * <ul>
 *   <li>Identifiers come only from the dataset model and catalog and are quoted; every value is a bound parameter.
 *       Fields are referenced by dataset field name only. Formulas are parsed by EasyBi's own grammar
 *       ({@link FormulaCompiler}), never passed through as SQL.</li>
 *   <li>Only tables the query needs are joined (the tables of its fields and their path to the base table).</li>
 *   <li>Row security of the base table goes in WHERE; that of a joined table in the ON clause of its own join, so an
 *       outer join can never bring back rows the user may not see (they come back as empty values instead). Joins
 *       below an outer join are nested, so an inner join there cannot cut rows of the outer side.</li>
 *   <li>A row-restricted table that the dataset joins INNER (or CROSS) but the query does not need still restricts
 *       the result, as a semi-join (EXISTS), so dropping a field never widens what a user sees and adds no
 *       fan-out.</li>
 *   <li>FULL joins keep unmatched rows of both sides, so neither WHERE nor ON can hold row security: both sides (the
 *       FULL-joined leaf and its parent) are read as derived tables that apply their own row policy and expose only
 *       visible columns, and the join itself is on key equality alone. MySQL and MariaDB have no FULL join.</li>
 *   <li>Range conditions are ON-clause comparisons of columns; CROSS joins are inner joins on a true condition,
 *       with the crossed table's row security in ON. Their columns are checked like join keys.</li>
 *   <li>Hidden columns cannot be used at all. Masked columns show only in masked form (in grouping, filtering and
 *       sorting alike) and can only be counted, in formulas too. Joins over hidden or masked key columns are
 *       refused.</li>
 *   <li>Measure modifiers and top N are window functions over the aggregated (already secured) rows.</li>
 *   <li>Measures that a one-to-many join would repeat (fan-out) produce a warning in the result.</li>
 *   <li>Multi-fact queries ("chasm trap"): when a measure would be repeated because another measure's table is
 *       joined (two one-to-many tables below a shared parent, or a measure on the parent next to one on a child),
 *       each group of measures is aggregated on its own, joining only the tables it, the dimensions and the filters
 *       need, with every table's row and column security applied as above. The branches are stacked with
 *       UNION ALL and grouped by the dimensions (so NULL dimension values match, and a value only one branch has
 *       still shows, with NULL or 0 for the others); that result takes the place of the aggregated rows, so HAVING,
 *       aggregate formulas mixing branches (computed from their parts), modifiers, top N, Others, sort and limit
 *       work on correct totals. Each measure gets the value a query of its own would give, without repeated rows.
 *       A filter on a table that would repeat a branch's measures (a column of another fact) restricts that branch
 *       through EXISTS, so it keeps the rows the join would keep, each once; where that would differ from the join
 *       (an outer-joined table with a filter that keeps empty values, a filter over two tables the branch does not
 *       join) the table is joined and the warning stays. A query with one measure table, or whose measures only a
 *       dimension or a filter repeats, compiles to the same SQL as before. With a FULL join the query stays one
 *       statement, with a warning. See {@link MultiFact}.</li>
 *   <li>Every error carries a code and the path of the offending part of the definition.</li>
 * </ul>
 */
public final class QueryCompiler {

    public static final int DEFAULT_LIMIT = 500;
    public static final int MAX_LIMIT = 10_000;
    static final int MAX_ITEMS = 50;
    static final int MAX_FILTERS = 100;
    static final int MAX_SORT = 10;
    static final int MAX_VALUES = 1000;
    static final int MAX_VALUE_LENGTH = 1000;
    static final int MAX_CALCULATED = 50;
    static final int MAX_HAVING = 20;
    static final int MAX_TOP_N = 1000;
    static final int MAX_MOVING_PERIODS = 366;
    private static final Pattern NAME = Pattern.compile("[a-z][a-z0-9_]{0,62}");

    /** {@code modifier} is set on measure columns that a modifier computes. */
    public record ResultColumn(String name, String label, FieldRole role, DataKind dataType, FieldFormat format,
                               boolean masked, String field, Aggregation aggregation, TimeGrain timeGrain,
                               ModifierType modifier) {
        public ResultColumn(String name, String label, FieldRole role, DataKind dataType, FieldFormat format,
                            boolean masked, String field, Aggregation aggregation, TimeGrain timeGrain) {
            this(name, label, role, dataType, format, masked, field, aggregation, timeGrain, null);
        }
    }

    /** {@code allowedValues} lists at most 20 of the caller's values; {@code allowedValueCount} has them all. */
    public record AppliedRowFilter(String table, String column, String attribute, List<String> allowedValues,
                                   int allowedValueCount) {
    }

    public record AppliedSecurity(List<AppliedRowFilter> rowFilters, List<String> maskedFields, boolean noRows,
                                  String noRowsReason) {
    }

    /** {@code sql} is null when the security plan leaves no rows; then nothing needs to run. */
    public record Compiled(String sql, Map<String, Object> params, List<ResultColumn> columns, List<String> warnings,
                           AppliedSecurity security, int limit, Set<String> joinedAliases) {
    }

    /** What a calculated field is, checked for one caller: its type, whether it aggregates, the fields it names. */
    public record FormulaInfo(DataKind dataType, boolean aggregate, List<String> references) {
    }

    private QueryCompiler() {
    }

    /**
     * @param plans the caller's access plan of every active table of the dataset, by table alias
     * @param today the current date, for relative date filters
     */
    public static Compiled compile(Dataset dataset, Map<String, TableAccessPlan> plans, QueryDefinition definition,
                                   LocalDate today) {
        return compile(dataset, plans, definition, today, PostgresDialect.INSTANCE);
    }

    /** As {@link #compile(Dataset, Map, QueryDefinition, LocalDate)}, in the SQL of the dataset's source engine. */
    public static Compiled compile(Dataset dataset, Map<String, TableAccessPlan> plans, QueryDefinition definition,
                                   LocalDate today, SqlDialect dialect) {
        return compile(dataset, plans, definition, today, dialect, MAX_LIMIT);
    }

    /**
     * As {@link #compile(Dataset, Map, QueryDefinition, LocalDate, SqlDialect)} with another row limit cap than
     * {@link #MAX_LIMIT} (exports allow more rows).
     */
    public static Compiled compile(Dataset dataset, Map<String, TableAccessPlan> plans, QueryDefinition definition,
                                   LocalDate today, SqlDialect dialect, int maxLimit) {
        Compilation c = new Compilation(dataset, plans, today, dialect);
        c.maxLimit = Math.max(1, maxLimit);
        return c.compile(definition);
    }

    /**
     * Checks one calculated field of the dataset for a caller ({@code plans}), or for anyone when {@code plans} is
     * null: errors are thrown as for a query (403 when it uses a field the caller may not use).
     */
    public static FormulaInfo describe(Dataset dataset, Map<String, TableAccessPlan> plans, String calculatedField) {
        Compilation c = new Compilation(dataset, plans == null ? openPlans(dataset) : plans, LocalDate.now(),
                PostgresDialect.INSTANCE);
        String expression = dataset.calculatedField(calculatedField).orElseThrow().expression();
        FormulaCompiler.Result r = c.formula(calculatedField, expression, c.new Fields(false));
        return new FormulaInfo(r.type(), r.aggregate(), r.references());
    }

    /** Access plans that show every column of every active table and restrict no rows (validation only). */
    public static Map<String, TableAccessPlan> openPlans(Dataset dataset) {
        Map<String, TableAccessPlan> open = new HashMap<>();
        for (DatasetTable table : dataset.tables()) {
            if (!table.active()) {
                continue;
            }
            List<PlannedColumn> columns = dataset.fields().stream()
                    .filter(f -> table.alias().equals(f.tableAlias()) && f.columnExists())
                    .map(f -> new AccessPlanner.PlannedColumn(f.column(), f.sourceType(), null))
                    .distinct().toList();
            open.put(table.alias(), new TableAccessPlan(table.tableId(), table.schema(), table.table(), columns,
                    List.of(), List.of(), false, null));
        }
        return open;
    }

    private static final class Compilation {

        /** Where a HAVING condition's aggregated value goes, until the statement shape is known. */
        private static final String VALUE = "\u0000value\u0000";

        /** The highest row limit a query may ask for. */
        private int maxLimit = MAX_LIMIT;

        private final Dataset dataset;
        private final Map<String, TableAccessPlan> plans;
        private final LocalDate today;
        private final SqlDialect dialect;
        private final Map<String, String> sqlAliases = new HashMap<>();
        private final Map<String, Object> params = new LinkedHashMap<>();
        private final Set<String> needed = new LinkedHashSet<>();
        private final Set<String> maskedFields = new LinkedHashSet<>();
        private final List<String> warnings = new ArrayList<>();
        private final List<String> items = new ArrayList<>();
        private final List<String> groupExpressions = new ArrayList<>();
        private final List<String> crossApplies = new ArrayList<>();
        private final List<ResultColumn> columns = new ArrayList<>();
        private final List<AnalyticStatement.Column> sources = new ArrayList<>();
        private final List<AnalyticStatement.Window> windows = new ArrayList<>();
        private final List<FanOut> fanOuts = new ArrayList<>();
        private final List<String> conditions = new ArrayList<>();
        private final List<String> having = new ArrayList<>();
        private final List<String> outer = new ArrayList<>();
        private final Set<String> secured = new LinkedHashSet<>();
        /** Tables read as row-filtered derived tables: both sides of a FULL join. */
        private final Set<String> prefiltered = new HashSet<>();
        private final Map<String, CalculatedField> adHoc = new LinkedHashMap<>();
        private final Map<String, FormulaCompiler.Result> formulas = new HashMap<>();
        /** The tables the statement being written joins: all needed tables, or one branch of a multi-fact query. */
        private Set<String> scope = needed;
        private final MultiFact fact;
        private final Set<String> dimensionTables = new LinkedHashSet<>();
        /** Per filter, in order: the tables it reads (for multi-fact branches). */
        private final List<MultiFact.FilterTables> filterTables = new ArrayList<>();
        /** The aggregate behind each measure item (stage-1 items after the dimensions). */
        private final Map<Integer, Aggregated> measureItems = new HashMap<>();
        /** Conditions on plain aggregates, with {@link #VALUE} where the aggregate goes. */
        private final List<Having> havingTargets = new ArrayList<>();
        /** Set when the query is compiled as one aggregate per fact branch. */
        private MultiFact.Plan plan;
        private final List<MultiFact.Unit> units = new ArrayList<>();
        private final Map<String, Integer> unitIndex = new HashMap<>();
        private final List<BranchSql> branchSql = new ArrayList<>();
        private final List<String> combinedHaving = new ArrayList<>();
        private AnalyticStatement.Top top;
        /** While set, filters compare each row's date moved forward by this offset (look-back aggregates). */
        private Shift shift;
        private boolean othersAsText;
        private int dimensionCount;

        /** An offset of {@code n} periods of {@code unit}. */
        private record Shift(TimeGrain unit, int n) {
        }

        /** A measure that could be overstated by fan-out: its label, the tables it adds up and its stage-1 item. */
        private record FanOut(String label, Set<String> tables, int item) {
        }

        /** A filter condition: its index in the query ({@code -1} for a look-back date condition) and its SQL. */
        private record Cond(int filter, String sql) {
        }

        /** A HAVING condition on a plain aggregate: its SQL with {@link #VALUE} for the value, and the value. */
        private record Having(String template, Target target) {
        }

        /** One branch of a multi-fact query: FROM, row security, and its semi-joins by filter index. */
        private record BranchSql(String from, List<String> secure, Map<Integer, Integer> existsOf,
                                 List<String> exists) {
        }

        Compilation(Dataset dataset, Map<String, TableAccessPlan> plans, LocalDate today, SqlDialect dialect) {
            this.dataset = dataset;
            this.plans = plans;
            this.today = today;
            this.dialect = dialect;
            this.fact = new MultiFact(dataset);
            for (int i = 0; i < dataset.tables().size(); i++) {
                sqlAliases.put(dataset.tables().get(i).alias(), "t" + i);
            }
        }

        Compiled compile(QueryDefinition q) {
            int limit = validateShape(q);
            needed.add(dataset.base().alias());
            for (int i = 0; i < q.calculatedFields().size(); i++) {
                CalculatedField c = q.calculatedFields().get(i);
                at("calculatedFields[" + i + "]", () -> declare(c));
            }
            for (CalculatedField c : adHoc.values()) {
                int i = q.calculatedFields().indexOf(c);
                at("calculatedFields[" + i + "].expression", () -> formula(c.name(), c.expression(),
                        new Fields(false)));
            }
            for (int i = 0; i < q.dimensions().size(); i++) {
                Dimension d = q.dimensions().get(i);
                at("dimensions[" + i + "]", () -> dimension(d));
            }
            dimensionCount = q.dimensions().size();
            for (int i = 0; i < q.measures().size(); i++) {
                Measure m = q.measures().get(i);
                String path = "measures[" + i + "]";
                at(path, () -> measure(m, path));
            }
            Set<String> names = new HashSet<>();
            for (int i = 0; i < columns.size(); i++) {
                ResultColumn c = columns.get(i);
                if (!names.add(c.name())) {
                    String path = i < dimensionCount ? "dimensions[" + i + "]" : "measures[" + (i - dimensionCount)
                            + "]";
                    throw error(HttpStatus.BAD_REQUEST, "DUPLICATE_COLUMN", "'" + c.name()
                            + "' appears twice in the query", path);
                }
            }
            for (int i = 0; i < q.filters().size(); i++) {
                Filter f = q.filters().get(i);
                at("filters[" + i + "]", () -> {
                    conditions.add(filter(f));
                    filterTables.add(filterTables(f));
                    return null;
                });
            }
            for (int i = 0; i < q.having().size(); i++) {
                HavingFilter h = q.having().get(i);
                at("having[" + i + "]", () -> having(h));
            }
            if (q.topN() != null) {
                at("topN", () -> top(q.topN()));
            }
            List<AnalyticStatement.SortKey> sortKeys = sortKeys(q);
            closeOverParents();
            checkJoinKeys();
            needed.forEach(this::requireActive);
            prepareFullJoins();
            planBranches();

            String noRowsReason = noRowsReason();
            boolean analytic = plan != null || !windows.isEmpty() || top != null || !outer.isEmpty();
            List<Cond> conds = new ArrayList<>();
            for (int i = 0; i < conditions.size(); i++) {
                conds.add(new Cond(i, conditions.get(i)));
            }
            Function<List<Cond>, String> statementOf;
            if (plan == null) {
                String from = from(dataset.base());
                List<String> secure = new ArrayList<>();
                if (!prefiltered.contains(dataset.base().alias())) {
                    addSecurity(secure, dataset.base());
                }
                String prefix = analytic ? "a" : "c";
                statementOf = cs -> {
                    List<String> where = new ArrayList<>(secure);
                    cs.forEach(c -> where.add(c.sql()));
                    return aggregate(prefix, from, where);
                };
            } else {
                writeBranches();
                statementOf = this::combined;
            }
            fanOutWarnings();

            AppliedSecurity security = new AppliedSecurity(appliedRowFilters(), List.copyOf(maskedFields),
                    noRowsReason != null, noRowsReason);
            if (noRowsReason != null) {
                return new Compiled(null, Map.of(), columns, warnings, security, limit, Set.copyOf(needed));
            }
            String aggregate = statementOf.apply(conds);
            String statement;
            String prefix = "";
            if (analytic) {
                Map<String, String> earlier = new LinkedHashMap<>();
                Map<Integer, String> wide = new LinkedHashMap<>();
                lookBack(q.filters(), statementOf, earlier, wide);
                prefix = AnalyticStatement.with(dialect, aggregate, windows, top, dimensionCount, outer, earlier,
                        wide);
                statement = AnalyticStatement.select(dialect, dimensionCount, sources, windows, top, outer, sortKeys,
                        this::othersLabel);
            } else {
                statement = aggregate;
                List<String> orderBy = new ArrayList<>();
                sortKeys.forEach(k -> orderBy.add(orderItem(k.column(), k.desc())));
                if (sortKeys.isEmpty()) {
                    for (int i = 0; i < dimensionCount; i++) {
                        orderBy.add(orderItem(i, false));
                    }
                }
                if (!orderBy.isEmpty()) {
                    // Without NULLS LAST the sort keys need expressions over the result columns: sort a derived table.
                    statement = dialect.supportsNullsLast() ? statement + " order by " + String.join(", ", orderBy)
                            : "select * from (" + statement + ") " + dialect.quote("q") + " order by "
                                    + String.join(", ", orderBy);
                }
            }
            params.put("limit", limit + 1);
            return new Compiled(prefix + dialect.limit(statement, "limit"), params, columns, warnings, security,
                    limit, Set.copyOf(needed));
        }

        /** The aggregated SELECT: items named {@code <prefix><i>}, row security, filters, GROUP BY and HAVING. */
        private String aggregate(String prefix, String from, List<String> where) {
            List<String> select = new ArrayList<>();
            for (int i = 0; i < items.size(); i++) {
                select.add(items.get(i) + " as " + dialect.quote(prefix + i));
            }
            return grouped(select, from, where, having);
        }

        /** A SELECT grouped by the dimensions, which come first in {@code select}. */
        private String grouped(List<String> select, String from, List<String> where, List<String> having) {
            StringBuilder sql = new StringBuilder("select ").append(String.join(", ", select))
                    .append(" from ").append(from);
            crossApplies.forEach(sql::append);
            if (!where.isEmpty()) {
                sql.append(" where ").append(String.join(" and ", where));
            }
            if (dimensionCount > 0) {
                List<String> groups = new ArrayList<>();
                for (int i = 1; i <= dimensionCount; i++) {
                    groups.add(dialect.supportsPositionalGroupBy() ? String.valueOf(i)
                            : groupExpressions.get(i - 1));
                }
                sql.append(" group by ").append(String.join(", ", groups));
            }
            if (!having.isEmpty()) {
                sql.append(" having ").append(String.join(" and ", having));
            }
            return sql.toString();
        }

        /**
         * Look-back aggregates for the comparisons and moving averages whose dates the query filters: the aggregated
         * query with those date filters applied to each row's date moved forward by the offset (for a moving average,
         * by any offset up to its periods), so the earlier periods they read are not filtered out. Row security,
         * the other filters and HAVING stay as they are.
         */
        private void lookBack(List<Filter> filters, Function<List<Cond>, String> statementOf,
                              Map<String, String> earlier, Map<Integer, String> wide) {
            for (int j = 0; j < windows.size(); j++) {
                AnalyticStatement.Window w = windows.get(j);
                boolean moving = w.type() == ModifierType.MOVING_AVERAGE;
                if (w.shiftUnit() == null && !moving) {
                    continue;
                }
                List<Integer> along = alongFilters(filters, w.along());
                TimeGrain grain = moving ? grainOf(w.along()) : w.shiftUnit();
                if (along.isEmpty() || grain == null) {
                    continue;
                }
                if (moving) {
                    List<Integer> offsets = new ArrayList<>();
                    for (int k = 0; k < w.periods(); k++) {
                        offsets.add(k);
                    }
                    wide.put(j, statementOf.apply(shifted(filters, along, grain, offsets)));
                } else if (!earlier.containsKey(AnalyticStatement.key(w))) {
                    earlier.put(AnalyticStatement.key(w), statementOf.apply(shifted(filters, along, grain,
                            List.of(w.shift()))));
                }
            }
        }

        /** Indexes of the filters on the (temporal, unmasked) field the dimension {@code along} groups. */
        private List<Integer> alongFilters(List<Filter> filters, int along) {
            ResultColumn a = columns.get(along);
            List<Integer> indexes = new ArrayList<>();
            if (a.masked() || a.field() == null) {
                return indexes;
            }
            for (int i = 0; i < filters.size(); i++) {
                if (a.field().equals(filters.get(i).field()) && temporal(filters.get(i).field())) {
                    indexes.add(i);
                }
            }
            return indexes;
        }

        private boolean temporal(String field) {
            Item item = item(field);
            if (item instanceof CalcItem c) {
                return c.result().type().temporal();
            }
            UsableField u = ((ColumnItem) item).usable();
            return !u.masked() && u.field().dataType().temporal();
        }

        /** The time grain of a dimension: its own, or DAY for a plain date; null otherwise. */
        private TimeGrain grainOf(int dimension) {
            ResultColumn a = columns.get(dimension);
            return a.timeGrain() != null ? a.timeGrain()
                    : a.dataType() == DataKind.DATE && !a.masked() ? TimeGrain.DAY : null;
        }

        /**
         * The filter conditions of a look-back aggregate: the date filters hold for the row's date moved by one of the
         * offsets. They are on a dimension's table, which every branch of a multi-fact query joins.
         */
        private List<Cond> shifted(List<Filter> filters, List<Integer> along, TimeGrain unit, List<Integer> offsets) {
            List<Cond> where = new ArrayList<>();
            for (int i = 0; i < conditions.size(); i++) {
                if (!along.contains(i)) {
                    where.add(new Cond(i, conditions.get(i)));
                }
            }
            List<String> alternatives = new ArrayList<>();
            for (int k : offsets) {
                List<String> parts = new ArrayList<>();
                for (int i : along) {
                    parts.add(k == 0 ? conditions.get(i) : shiftedFilter(filters.get(i), new Shift(unit, k)));
                }
                alternatives.add("(" + String.join(" and ", parts) + ")");
            }
            where.add(new Cond(-1, alternatives.size() == 1 ? alternatives.getFirst()
                    : "(" + String.join(" or ", alternatives) + ")"));
            return where;
        }

        private String shiftedFilter(Filter f, Shift offset) {
            shift = offset;
            try {
                return filter(f);
            } finally {
                shift = null;
            }
        }

        /** The expression moved by the current shift, when there is one. */
        private String shifted(String expression) {
            return shift == null ? expression : dialect.shiftTemporal(shift.unit(), expression, shift.n());
        }

        /** The first column of the kept rows, as text when the Others row makes the column text. */
        private String othersLabel(String firstColumn) {
            return othersAsText ? dialect.castToText(firstColumn) : firstColumn;
        }

        // ---- shape --------------------------------------------------------------------------------------------

        private int validateShape(QueryDefinition q) {
            if (q.dimensions().isEmpty() && q.measures().isEmpty()) {
                throw error(HttpStatus.BAD_REQUEST, "EMPTY_QUERY", "Choose at least one dimension or measure", null);
            }
            if (q.dimensions().size() > MAX_ITEMS || q.measures().size() > MAX_ITEMS) {
                throw error(HttpStatus.BAD_REQUEST, "TOO_MANY_ITEMS", "A query can have at most " + MAX_ITEMS
                        + " dimensions and " + MAX_ITEMS + " measures", null);
            }
            if (q.filters().size() > MAX_FILTERS) {
                throw error(HttpStatus.BAD_REQUEST, "TOO_MANY_ITEMS", "A query can have at most " + MAX_FILTERS
                        + " filters", "filters");
            }
            if (q.sort().size() > MAX_SORT) {
                throw error(HttpStatus.BAD_REQUEST, "TOO_MANY_ITEMS", "A query can sort by at most " + MAX_SORT
                        + " columns", "sort");
            }
            if (q.calculatedFields().size() > MAX_CALCULATED) {
                throw error(HttpStatus.BAD_REQUEST, "TOO_MANY_ITEMS", "A query can define at most " + MAX_CALCULATED
                        + " calculated fields", "calculatedFields");
            }
            if (q.having().size() > MAX_HAVING) {
                throw error(HttpStatus.BAD_REQUEST, "TOO_MANY_ITEMS", "A query can have at most " + MAX_HAVING
                        + " HAVING conditions", "having");
            }
            int limit = q.limit() == null ? DEFAULT_LIMIT : q.limit();
            if (limit < 1 || limit > maxLimit) {
                throw error(HttpStatus.BAD_REQUEST, "INVALID_LIMIT", "The row limit must be between 1 and "
                        + maxLimit, "limit");
            }
            return limit;
        }

        /** Registers an ad hoc calculated field; its formula is checked right after all are registered. */
        private Void declare(CalculatedField c) {
            if (c == null || c.name() == null || !NAME.matcher(c.name()).matches()) {
                throw bad("INVALID_NAME", "A calculated field needs a name that starts with a letter and uses only "
                        + "a-z, 0-9 and _ (max 63)");
            }
            if (dataset.field(c.name()).isPresent() || dataset.calculatedField(c.name()).isPresent()
                    || adHoc.containsKey(c.name())) {
                throw bad("NAME_CONFLICT", "The name '" + c.name() + "' is already used by a field of the dataset "
                        + "or another calculated field");
            }
            if (c.label() != null && c.label().length() > 200) {
                throw bad("INVALID_NAME", "The label of '" + c.name() + "' is too long");
            }
            adHoc.put(c.name(), c);
            return null;
        }

        // ---- fields -------------------------------------------------------------------------------------------

        private record UsableField(DatasetField field, PlannedColumn column, String sqlAlias) {
            boolean masked() {
                return column.masked();
            }

            /** The column as the user may see it. */
            String visible(SqlDialect dialect) {
                return SecuredQueryBuilder.expression(column, sqlAlias, dialect);
            }

            String raw(SqlDialect dialect) {
                return dialect.column(sqlAlias, column.name());
            }
        }

        /** A dataset column field, or a calculated field (from the dataset or the query) with its compiled formula. */
        private sealed interface Item {
        }

        private record ColumnItem(UsableField usable) implements Item {
        }

        private record CalcItem(String name, String label, FieldFormat format, Aggregation aggregation,
                                FormulaCompiler.Result result) implements Item {
            FieldFormat formatOrDefault() {
                return format != null ? format : defaultFormat(result.type());
            }
        }

        private Item item(String name) {
            if (name == null || name.isBlank()) {
                throw bad("MISSING_FIELD", "A field name is missing");
            }
            if (dataset.field(name).isPresent()) {
                return new ColumnItem(usable(dataset.field(name).get()));
            }
            var stored = dataset.calculatedField(name);
            if (stored.isPresent()) {
                var c = stored.get();
                return new CalcItem(name, c.label(), c.format(), c.aggregation(), formula(name, c.expression(),
                        new Fields(true)));
            }
            CalculatedField c = adHoc.get(name);
            if (c != null) {
                String label = c.label() == null || c.label().isBlank() ? humanize(name) : c.label().trim();
                return new CalcItem(name, label, c.format(), null, formula(name, c.expression(), new Fields(true)));
            }
            throw bad("UNKNOWN_FIELD", "The dataset has no field '" + DatasetResolver.shorten(name) + "'");
        }

        /** Compiles a calculated field once per query (with scope {@code fields}); errors name the field. */
        FormulaCompiler.Result formula(String name, String expression, Fields fields) {
            if (fields.record && formulas.containsKey(name)) {
                return formulas.get(name);
            }
            try {
                FormulaCompiler.Result result = FormulaCompiler.compile(expression, fields, dialect, today);
                if (fields.record) {
                    formulas.put(name, result);
                }
                return result;
            } catch (ApiErrorsException e) {
                throw e.withField(name);
            }
        }

        /**
         * Field resolution for formulas. When {@code record} is false the formula is only checked: nothing is
         * joined, bound or listed as masked (ad hoc fields are checked even when the query does not use them).
         */
        final class Fields implements FormulaCompiler.Scope {
            private final boolean record;

            Fields(boolean record) {
                this.record = record;
            }

            @Override
            public Ref resolve(String name) {
                Ref ref = lookup(name);
                if (ref != null) {
                    return ref;
                }
                List<String> byLabel = new ArrayList<>();
                dataset.fields().stream().filter(f -> name.equalsIgnoreCase(f.label())).forEach(f ->
                        byLabel.add(f.name()));
                dataset.calculatedFields().stream().filter(f -> name.equalsIgnoreCase(f.label())).forEach(f ->
                        byLabel.add(f.name()));
                adHoc.values().stream().filter(f -> name.equalsIgnoreCase(f.label())).forEach(f ->
                        byLabel.add(f.name()));
                return byLabel.size() == 1 ? lookup(byLabel.getFirst()) : null;
            }

            private Ref lookup(String name) {
                var field = dataset.field(name);
                if (field.isPresent()) {
                    try {
                        UsableField u = record ? usable(field.get()) : check(field.get());
                        return new Ref.Column(name, u.raw(dialect), u.field().dataType(), u.masked(),
                                u.field().tableAlias());
                    } catch (ApiErrorsException e) {
                        ApiError first = e.errors().getFirst();
                        return new Ref.Denied(e.status(), first.code(), first.message());
                    }
                }
                var calculated = dataset.calculatedField(name);
                if (calculated.isPresent()) {
                    return new Ref.Calculated(name, calculated.get().expression());
                }
                CalculatedField c = adHoc.get(name);
                return c == null ? null : new Ref.Calculated(name, c.expression());
            }

            @Override
            public String bind(Object value) {
                return record ? Compilation.this.bind(value) : ":check";
            }
        }

        private UsableField usable(String name) {
            if (name == null || name.isBlank()) {
                throw bad("MISSING_FIELD", "A field name is missing");
            }
            return usable(dataset.field(name).orElseThrow(() ->
                    bad("UNKNOWN_FIELD", "The dataset has no field '" + DatasetResolver.shorten(name) + "'")));
        }

        /** The field's column for this user; it and its table become part of the query. */
        private UsableField usable(DatasetField field) {
            UsableField u = check(field);
            needed.add(field.tableAlias());
            if (u.masked()) {
                maskedFields.add(field.name());
            }
            return u;
        }

        /** The field's column for this user, without adding it to the query. */
        private UsableField check(DatasetField field) {
            String name = field.name();
            DatasetTable table = dataset.table(field.tableAlias()).orElseThrow();
            if (!table.active() || !field.columnExists()) {
                throw error(HttpStatus.CONFLICT, "SOURCE_CHANGED", "Field '" + name + "' uses " + table.qualifiedName()
                        + "." + field.column() + ", which no longer exists in the source. Update the dataset.", null);
            }
            TableAccessPlan plan = plans.get(table.alias());
            if (plan == null || plan.hiddenColumns().contains(field.column())) {
                throw error(HttpStatus.FORBIDDEN, "FIELD_HIDDEN", "You do not have access to field '" + name + "'",
                        null);
            }
            PlannedColumn column = plan.columns().stream().filter(c -> c.name().equals(field.column())).findFirst()
                    .orElseThrow(() -> error(HttpStatus.CONFLICT, "SOURCE_CHANGED", "Field '" + name
                            + "' uses a column the source no longer has. Update the dataset.", null));
            return new UsableField(field, column, sqlAliases.get(table.alias()));
        }

        private Void dimension(Dimension d) {
            if (d == null) {
                throw bad("EMPTY_ITEM", "A dimension is empty");
            }
            Item item = item(d.field());
            if (item instanceof CalcItem c) {
                calculatedDimension(c, d.timeGrain());
                return null;
            }
            UsableField u = ((ColumnItem) item).usable();
            DatasetField f = u.field();
            dimensionTables.add(f.tableAlias());
            if (d.timeGrain() == null) {
                addDimension(u.visible(dialect), new ResultColumn(f.name(), f.label(), FieldRole.DIMENSION,
                        u.masked() ? DataKind.TEXT : f.dataType(), u.masked() ? FieldFormat.TEXT : f.format(),
                        u.masked(), f.name(), null, null));
                return null;
            }
            if (u.masked()) {
                throw error(HttpStatus.FORBIDDEN, "FIELD_MASKED", "Field '" + f.name() + "' is masked for you, so it "
                        + "cannot be grouped by date", null);
            }
            if (!f.dataType().temporal()) {
                throw bad("INVALID_TIME_GRAIN", "A time grain needs a date or timestamp field; '" + f.name() + "' is "
                        + f.dataType().name().toLowerCase(Locale.ROOT));
            }
            String grain = d.timeGrain().name().toLowerCase(Locale.ROOT);
            addDimension(dialect.timeGrain(d.timeGrain(), u.raw(dialect)), new ResultColumn(f.name() + "__" + grain,
                    f.label() + " (" + capitalize(grain) + ")", FieldRole.DIMENSION, DataKind.DATE, FieldFormat.DATE,
                    false, f.name(), null, d.timeGrain()));
            return null;
        }

        private void calculatedDimension(CalcItem c, TimeGrain timeGrain) {
            FormulaCompiler.Result r = c.result();
            if (r.aggregate()) {
                throw bad("AGGREGATE_AS_DIMENSION", "'" + c.name() + "' is an aggregate formula, so it can only be "
                        + "a measure");
            }
            dimensionTables.addAll(r.tables());
            String expression = r.sql();
            if (!dialect.supportsPositionalGroupBy()) {
                // GROUP BY would repeat an expression with differently named parameters: compute it once per row.
                String alias = "k" + crossApplies.size();
                crossApplies.add(dialect.crossApply(expression, alias));
                expression = dialect.column(alias, "v");
            }
            if (timeGrain == null) {
                addDimension(expression, new ResultColumn(c.name(), c.label(), FieldRole.DIMENSION, r.type(),
                        c.formatOrDefault(), false, c.name(), null, null));
                return;
            }
            if (!r.type().temporal()) {
                throw bad("INVALID_TIME_GRAIN", "A time grain needs a date or timestamp field; '" + c.name() + "' is "
                        + r.type().name().toLowerCase(Locale.ROOT));
            }
            String grain = timeGrain.name().toLowerCase(Locale.ROOT);
            addDimension(dialect.timeGrain(timeGrain, expression), new ResultColumn(c.name() + "__" + grain,
                    c.label() + " (" + capitalize(grain) + ")", FieldRole.DIMENSION, DataKind.DATE, FieldFormat.DATE,
                    false, c.name(), null, timeGrain));
        }

        private void addDimension(String expression, ResultColumn column) {
            groupExpressions.add(expression);
            sources.add(new AnalyticStatement.Column(Source.item(items.size()), null));
            items.add(expression);
            columns.add(column);
        }

        // ---- measures -----------------------------------------------------------------------------------------

        /**
         * An aggregated value: its SQL, its result column, the tables it adds up, how Others folds it, the tables it
         * reads, whether it counts, and the formula when it is an aggregate formula.
         */
        private record Aggregated(String expression, ResultColumn column, Set<String> fanTables,
                                  Aggregation combine, Set<String> tables, boolean counting,
                                  FormulaCompiler.Result formula) {
        }

        private Void measure(Measure m, String path) {
            if (m == null) {
                throw bad("EMPTY_ITEM", "A measure is empty");
            }
            Aggregated a = aggregated(m.field(), m.aggregation());
            if (m.modifier() == null) {
                // Without a modifier every result column is its own item: the plain statement selects them in order.
                int item = items.size();
                items.add(a.expression());
                measureItems.put(item, a);
                columns.add(a.column());
                sources.add(new AnalyticStatement.Column(Source.item(item), a.combine()));
                fanOuts.add(new FanOut(a.column().label(), a.fanTables(), item));
                return null;
            }
            int item = measureItem(a);
            ResultColumn column = at(path + ".modifier", () -> modifier(m.modifier(), item, a.column()));
            columns.add(column);
            sources.add(new AnalyticStatement.Column(Source.window(windows.size() - 1), null));
            fanOuts.add(new FanOut(column.label(), a.fanTables(), item));
            return null;
        }

        /** The stage-1 item computing an aggregate, shared by measures that aggregate the same way. */
        private int measureItem(Aggregated a) {
            for (int i = dimensionCount; i < items.size(); i++) {
                if (items.get(i).equals(a.expression())) {
                    return i;
                }
            }
            items.add(a.expression());
            measureItems.put(items.size() - 1, a);
            return items.size() - 1;
        }

        private Aggregated aggregated(String name, Aggregation requested) {
            if (name == null) {
                if (requested != null && requested != Aggregation.COUNT) {
                    throw bad("INVALID_AGGREGATION", "A measure without a field can only COUNT rows");
                }
                return new Aggregated("count(*)", new ResultColumn("row_count", "Row Count", FieldRole.MEASURE,
                        DataKind.NUMBER, FieldFormat.NUMBER, false, null, Aggregation.COUNT, null),
                        Set.of(dataset.base().alias()), Aggregation.SUM, Set.of(dataset.base().alias()), true, null);
            }
            Item item = item(name);
            if (item instanceof CalcItem c) {
                return calculatedMeasure(c, requested);
            }
            UsableField u = ((ColumnItem) item).usable();
            DatasetField f = u.field();
            Aggregation aggregation = requested != null ? requested
                    : f.aggregation() != Aggregation.NONE ? f.aggregation() : Aggregation.COUNT;
            if (aggregation == Aggregation.NONE) {
                throw bad("INVALID_AGGREGATION", "Measure '" + f.name() + "' needs an aggregation");
            }
            if (u.masked() && aggregation != Aggregation.COUNT && aggregation != Aggregation.COUNT_DISTINCT) {
                throw error(HttpStatus.FORBIDDEN, "FIELD_MASKED", "Field '" + f.name() + "' is masked for you; it can "
                        + "only be counted (COUNT or COUNT_DISTINCT)", null);
            }
            checkAggregation(f.name(), aggregation, f.dataType());
            String expression = aggregate(aggregation, u.raw(dialect));
            boolean counting = aggregation == Aggregation.COUNT || aggregation == Aggregation.COUNT_DISTINCT;
            String agg = aggregation.name().toLowerCase(Locale.ROOT);
            String label = aggregation == f.aggregation() ? f.label()
                    : capitalize(agg.replace('_', ' ')) + " of " + f.label();
            ResultColumn column = new ResultColumn(f.name() + "__" + agg, label, FieldRole.MEASURE,
                    counting || aggregation == Aggregation.SUM || aggregation == Aggregation.AVG ? DataKind.NUMBER
                            : f.dataType(),
                    counting ? FieldFormat.NUMBER : f.format(), false, f.name(), aggregation, null);
            return new Aggregated(expression, column, additive(aggregation) ? Set.of(f.tableAlias()) : Set.of(),
                    combine(aggregation), Set.of(f.tableAlias()), counting, null);
        }

        private Aggregated calculatedMeasure(CalcItem c, Aggregation requested) {
            FormulaCompiler.Result r = c.result();
            if (r.aggregate()) {
                if (requested != null && requested != Aggregation.NONE) {
                    throw bad("INVALID_AGGREGATION", "'" + c.name() + "' is an aggregate formula; it cannot be "
                            + "aggregated again with " + requested);
                }
                Set<String> tables = new LinkedHashSet<>(r.additiveTables());
                if (r.countsRows()) {
                    tables.add(dataset.base().alias());
                }
                return new Aggregated(r.sql(), new ResultColumn(c.name(), c.label(), FieldRole.MEASURE, r.type(),
                        c.formatOrDefault(), false, c.name(), null, null), tables, null, Set.copyOf(r.tables()),
                        false, r);
            }
            Aggregation aggregation = requested != null ? requested
                    : c.aggregation() != null && c.aggregation() != Aggregation.NONE ? c.aggregation()
                    : r.type() == DataKind.NUMBER ? Aggregation.SUM : Aggregation.COUNT;
            if (aggregation == Aggregation.NONE) {
                throw bad("INVALID_AGGREGATION", "Measure '" + c.name() + "' needs an aggregation");
            }
            checkAggregation(c.name(), aggregation, r.type());
            boolean counting = aggregation == Aggregation.COUNT || aggregation == Aggregation.COUNT_DISTINCT;
            String agg = aggregation.name().toLowerCase(Locale.ROOT);
            String label = aggregation == c.aggregation() ? c.label()
                    : capitalize(agg.replace('_', ' ')) + " of " + c.label();
            ResultColumn column = new ResultColumn(c.name() + "__" + agg, label, FieldRole.MEASURE,
                    counting || aggregation == Aggregation.SUM || aggregation == Aggregation.AVG ? DataKind.NUMBER
                            : r.type(),
                    counting ? FieldFormat.NUMBER : c.formatOrDefault(), false, c.name(), aggregation, null);
            return new Aggregated(aggregate(aggregation, r.sql()), column,
                    additive(aggregation) ? r.tables() : Set.of(), combine(aggregation), Set.copyOf(r.tables()),
                    counting, null);
        }

        private String aggregate(Aggregation aggregation, String value) {
            return switch (aggregation) {
                case SUM -> "sum(" + value + ")";
                case AVG -> dialect.avg(value);
                case MIN -> "min(" + value + ")";
                case MAX -> "max(" + value + ")";
                case COUNT -> "count(" + value + ")";
                case COUNT_DISTINCT -> "count(distinct " + value + ")";
                case NONE -> throw new IllegalStateException();
            };
        }

        private static boolean additive(Aggregation a) {
            return a == Aggregation.SUM || a == Aggregation.AVG || a == Aggregation.COUNT;
        }

        /** How the measure folds into an Others row: counts and sums add up, MIN and MAX stay; others cannot. */
        private static Aggregation combine(Aggregation a) {
            return switch (a) {
                case SUM, COUNT -> Aggregation.SUM;
                case MIN, MAX -> a;
                default -> null;
            };
        }

        private static void checkAggregation(String field, Aggregation aggregation, DataKind kind) {
            try {
                DatasetResolver.checkAggregation(field, aggregation, kind);
            } catch (ApiException e) {
                throw bad("INVALID_AGGREGATION", e.getMessage());
            }
        }

        // ---- modifiers ----------------------------------------------------------------------------------------

        private ResultColumn modifier(Modifier mod, int item, ResultColumn base) {
            ModifierType type = mod.type();
            if (type == null) {
                throw bad("INVALID_MODIFIER", "A modifier needs a type: one of " + List.of(ModifierType.values()));
            }
            boolean ranking = type == ModifierType.RANK || type == ModifierType.DENSE_RANK;
            boolean partitioned = ranking || type == ModifierType.PERCENT_OF_TOTAL;
            boolean period = type.name().startsWith("PREVIOUS_PERIOD") || type.name().startsWith("LAST_YEAR");
            if (!ranking && base.dataType() != DataKind.NUMBER) {
                throw bad("INVALID_MODIFIER", type + " needs a numeric measure; '" + base.name() + "' is "
                        + base.dataType().name().toLowerCase(Locale.ROOT));
            }
            if (!partitioned && !mod.partitionBy().isEmpty()) {
                throw bad("INVALID_MODIFIER", "partitionBy applies to PERCENT_OF_TOTAL, RANK and DENSE_RANK only; "
                        + type + " runs within the other dimensions");
            }
            if (partitioned && mod.along() != null) {
                throw bad("INVALID_MODIFIER", "along does not apply to " + type + "; use partitionBy");
            }
            if (type != ModifierType.MOVING_AVERAGE && mod.periods() != null) {
                throw bad("INVALID_MODIFIER", "periods applies to MOVING_AVERAGE only");
            }
            if (!ranking && mod.direction() != null) {
                throw bad("INVALID_MODIFIER", "direction applies to RANK and DENSE_RANK only");
            }
            List<Integer> partition = new ArrayList<>();
            for (String p : mod.partitionBy()) {
                int index = dimensionIndex(p, "partitionBy");
                if (partition.contains(index)) {
                    throw bad("INVALID_MODIFIER", "'" + p + "' is listed twice in partitionBy");
                }
                partition.add(index);
            }
            int along = partitioned ? -1 : along(mod.along(), type);
            int periods = 0;
            if (type == ModifierType.MOVING_AVERAGE) {
                if (mod.periods() == null || mod.periods() < 2 || mod.periods() > MAX_MOVING_PERIODS) {
                    throw bad("INVALID_MODIFIER", "A moving average needs periods between 2 and "
                            + MAX_MOVING_PERIODS);
                }
                periods = mod.periods();
            }
            TimeGrain unit = null;
            int shift = 0;
            if (period) {
                ResultColumn a = columns.get(along);
                TimeGrain grain = a.timeGrain() != null ? a.timeGrain()
                        : a.dataType() == DataKind.DATE && !a.masked() ? TimeGrain.DAY : null;
                if (grain == null) {
                    throw bad("MODIFIER_NEEDS_TIME_GRAIN", type + " compares periods, so '" + a.name() + "' needs a "
                            + "time grain (or must be a date)");
                }
                boolean lastYear = type.name().startsWith("LAST_YEAR");
                unit = !lastYear ? grain : grain == TimeGrain.WEEK ? TimeGrain.WEEK : TimeGrain.YEAR;
                shift = !lastYear ? 1 : grain == TimeGrain.WEEK ? 52 : 1;
            }
            windows.add(new AnalyticStatement.Window(type, item, along, List.copyOf(partition), periods,
                    mod.direction() != QueryDefinition.Direction.ASC, unit, shift));
            boolean percent = type == ModifierType.PERCENT_OF_TOTAL || type.name().endsWith("PERCENT_CHANGE");
            String suffix = type.name().toLowerCase(Locale.ROOT);
            return new ResultColumn(base.name() + "__" + suffix, base.label() + " (" + phrase(type, periods) + ")",
                    FieldRole.MEASURE, DataKind.NUMBER, percent ? FieldFormat.PERCENT
                    : ranking ? FieldFormat.NUMBER : base.format(), false, base.field(), base.aggregation(), null,
                    type);
        }

        private int along(String name, ModifierType type) {
            if (name != null) {
                return dimensionIndex(name, "along");
            }
            List<Integer> temporal = new ArrayList<>();
            for (int i = 0; i < dimensionCount; i++) {
                if (columns.get(i).dataType().temporal()) {
                    temporal.add(i);
                }
            }
            if (temporal.size() == 1) {
                return temporal.getFirst();
            }
            if (dimensionCount == 1) {
                return 0;
            }
            throw bad("MODIFIER_NEEDS_ALONG", type + " needs 'along': the dimension it runs along"
                    + (dimensionCount == 0 ? ", and the query has no dimensions" : ""));
        }

        /** The index of a dimension of the query, by result column name or field name. */
        private int dimensionIndex(String name, String property) {
            for (int i = 0; i < dimensionCount; i++) {
                if (columns.get(i).name().equals(name)) {
                    return i;
                }
            }
            for (int i = 0; i < dimensionCount; i++) {
                if (name != null && name.equals(columns.get(i).field())) {
                    return i;
                }
            }
            throw bad("NOT_A_DIMENSION", property + " '" + DatasetResolver.shorten(String.valueOf(name))
                    + "' is not a dimension of the query");
        }

        private static String phrase(ModifierType type, int periods) {
            return switch (type) {
                case PERCENT_OF_TOTAL -> "% of total";
                case RUNNING_TOTAL -> "running total";
                case RANK -> "rank";
                case DENSE_RANK -> "dense rank";
                case MOVING_AVERAGE -> periods + "-period moving average";
                case PREVIOUS_PERIOD_VALUE -> "previous period";
                case PREVIOUS_PERIOD_DIFFERENCE -> "change vs previous period";
                case PREVIOUS_PERIOD_PERCENT_CHANGE -> "% change vs previous period";
                case LAST_YEAR_VALUE -> "same period last year";
                case LAST_YEAR_DIFFERENCE -> "change vs last year";
                case LAST_YEAR_PERCENT_CHANGE -> "% change vs last year";
            };
        }

        // ---- filters ------------------------------------------------------------------------------------------

        private String filter(Filter f) {
            if (f == null || f.operator() == null) {
                throw bad("INVALID_FILTER", "Every filter needs a field and an operator");
            }
            Item item = item(f.field());
            List<String> texts = values(f.field(), f.operator(), f.values());
            if (item instanceof CalcItem c) {
                if (c.result().aggregate()) {
                    throw bad("AGGREGATE_IN_FILTER", "'" + c.name() + "' is an aggregate formula; filter it with "
                            + "'having'");
                }
                if (f.operator() == Operator.RELATIVE_DATE) {
                    return relativeDate(c.name(), shifted(c.result().sql()), c.result().type(), false,
                            texts.getFirst());
                }
                return condition(shifted(c.result().sql()), c.result().type(), f.operator(), texts);
            }
            UsableField u = ((ColumnItem) item).usable();
            if (f.operator() == Operator.RELATIVE_DATE) {
                return relativeDate(u.field().name(), shifted(u.raw(dialect)), u.field().dataType(), u.masked(),
                        texts.getFirst());
            }
            // Masked fields are compared in their masked (text) form (and never shifted: see alongFilters).
            return condition(shifted(u.visible(dialect)), u.masked() ? DataKind.TEXT : u.field().dataType(),
                    f.operator(), texts);
        }

        /** {@code e} compared with bound values of {@code kind}. */
        private String condition(String e, DataKind kind, Operator operator, List<String> texts) {
            IntFunction<Object> value = i -> dialect.bind(texts.get(i), kind);
            return switch (operator) {
                case EQ -> e + " = " + bind(value.apply(0));
                case NEQ -> dialect.distinctFrom(e, bind(value.apply(0)));
                case GT -> e + " > " + bind(value.apply(0));
                case GTE -> e + " >= " + bind(value.apply(0));
                case LT -> e + " < " + bind(value.apply(0));
                case LTE -> e + " <= " + bind(value.apply(0));
                case IN -> e + " in (" + bind(typedAll(texts, kind)) + ")";
                case NOT_IN -> "(" + e + " is null or " + e + " not in (" + bind(typedAll(texts, kind)) + "))";
                case BETWEEN -> e + " between " + bind(value.apply(0)) + " and " + bind(value.apply(1));
                case CONTAINS -> dialect.likeInsensitive(e,
                        bind("%" + dialect.escapeLike(texts.getFirst()) + "%"));
                case STARTS_WITH -> dialect.likeInsensitive(e, bind(dialect.escapeLike(texts.getFirst()) + "%"));
                case IS_NULL -> e + " is null";
                case IS_NOT_NULL -> e + " is not null";
                case RELATIVE_DATE -> throw new IllegalStateException();
            };
        }

        /**
         * The tables a filter reads, and whether it rejects a row whose columns are all empty: a comparison of a
         * plain, unmasked column. Calculated fields and masks may turn an empty value into something.
         */
        private MultiFact.FilterTables filterTables(Filter f) {
            Item item = item(f.field());
            if (item instanceof CalcItem c) {
                return new MultiFact.FilterTables(Set.copyOf(c.result().tables()), false);
            }
            UsableField u = ((ColumnItem) item).usable();
            boolean rejects = !u.masked() && switch (f.operator()) {
                case NEQ, NOT_IN, IS_NULL -> false;
                default -> true;
            };
            return new MultiFact.FilterTables(Set.of(u.field().tableAlias()), rejects);
        }

        private String relativeDate(String name, String raw, DataKind kind, boolean masked, String value) {
            if (masked) {
                throw error(HttpStatus.FORBIDDEN, "FIELD_MASKED", "Field '" + name + "' is masked for you, so it "
                        + "cannot be filtered by date", null);
            }
            if (!kind.temporal()) {
                throw bad("INVALID_FILTER", "RELATIVE_DATE needs a date or timestamp field; '" + name
                        + "' is not one");
            }
            RelativeDates.Period period;
            try {
                period = RelativeDates.Period.valueOf(value);
            } catch (IllegalArgumentException e) {
                throw bad("INVALID_FILTER_VALUE", "Unknown relative date '" + DatasetResolver.shorten(value)
                        + "'. Use one of " + List.of(RelativeDates.Period.values()));
            }
            RelativeDates.Range range = RelativeDates.range(period, today);
            return "(" + raw + " >= " + bind(dialect.bindDate(range.from())) + " and " + raw + " < "
                    + bind(dialect.bindDate(range.to())) + ")";
        }

        /** Checks the number and kind of values for the operator and returns them as text. */
        private static List<String> values(String field, Operator operator, List<Object> values) {
            int n = values.size();
            boolean ok = switch (operator) {
                case IS_NULL, IS_NOT_NULL -> n == 0;
                case IN, NOT_IN -> n >= 1 && n <= MAX_VALUES;
                case BETWEEN -> n == 2;
                default -> n == 1;
            };
            if (!ok) {
                String expected = switch (operator) {
                    case IS_NULL, IS_NOT_NULL -> "no values";
                    case IN, NOT_IN -> "between 1 and " + MAX_VALUES + " values";
                    case BETWEEN -> "two values";
                    default -> "exactly one value";
                };
                throw bad("INVALID_FILTER_VALUE", "The " + operator + " filter on '" + field + "' needs "
                        + expected);
            }
            List<String> texts = new ArrayList<>(n);
            for (Object value : values) {
                texts.add(text(field, value));
            }
            return texts;
        }

        private static String text(String field, Object value) {
            String text = switch (value) {
                case null -> throw bad("INVALID_FILTER_VALUE", "A filter value on '" + field + "' is empty; use "
                        + "IS_NULL to match empty values");
                case String s -> s;
                case Boolean b -> b.toString();
                case BigDecimal d -> d.toPlainString();
                case Integer i -> i.toString();
                case Long l -> l.toString();
                case Short s -> s.toString();
                case BigInteger i -> i.toString();
                case Double d when Double.isFinite(d) -> BigDecimal.valueOf(d).toPlainString();
                case Float d when Float.isFinite(d) -> BigDecimal.valueOf(d).toPlainString();
                default -> throw bad("INVALID_FILTER_VALUE", "Filter values on '" + field + "' must be text, numbers "
                        + "or true/false");
            };
            if (text.length() > MAX_VALUE_LENGTH) {
                throw bad("INVALID_FILTER_VALUE", "A filter value on '" + field + "' is too long");
            }
            return text;
        }

        private List<Object> typedAll(List<String> texts, DataKind kind) {
            return texts.stream().map(t -> dialect.bind(t, kind)).toList();
        }

        private String bind(Object value) {
            String name = "p" + params.size();
            params.put(name, value);
            return ":" + name;
        }

        // ---- HAVING and top N ---------------------------------------------------------------------------------

        private Void having(HavingFilter h) {
            if (h == null || h.operator() == null) {
                throw bad("INVALID_FILTER", "Every HAVING condition needs an operator (and a field, unless it "
                        + "counts rows)");
            }
            if (h.operator() == Operator.CONTAINS || h.operator() == Operator.STARTS_WITH
                    || h.operator() == Operator.RELATIVE_DATE) {
                throw bad("OPERATOR_NOT_ALLOWED", h.operator() + " cannot be used in HAVING; use EQ, NEQ, GT, GTE, "
                        + "LT, LTE, BETWEEN, IN, NOT_IN, IS_NULL or IS_NOT_NULL");
            }
            List<String> texts = values(String.valueOf(h.field()), h.operator(), h.values());
            Target t = target(h.field(), h.aggregation());
            if (t.source() != null && t.source().window() >= 0) {
                outer.add(condition(dialect.column("x", t.source().name()), t.kind(), h.operator(), texts));
            } else {
                String template = condition(VALUE, t.kind(), h.operator(), texts);
                havingTargets.add(new Having(template, t));
                having.add(template.replace(VALUE, t.expression()));
            }
            return null;
        }

        private Void top(TopN t) {
            if (t.n() == null || t.n() < 1 || t.n() > MAX_TOP_N) {
                throw bad("INVALID_TOP_N", "topN needs n between 1 and " + MAX_TOP_N);
            }
            if (t.field() == null && t.aggregation() == null) {
                throw bad("INVALID_TOP_N", "topN needs the measure to rank by (field)");
            }
            List<Integer> partition = new ArrayList<>();
            for (String p : t.partitionBy()) {
                int index = dimensionIndex(p, "partitionBy");
                if (!partition.contains(index)) {
                    partition.add(index);
                }
            }
            if (partition.size() >= dimensionCount) {
                throw bad("INVALID_TOP_N", "topN needs a dimension to rank that is not in partitionBy");
            }
            boolean others = Boolean.TRUE.equals(t.others());
            if (others && (!partition.isEmpty() || dimensionCount != 1)) {
                throw bad("INVALID_TOP_N", "An Others row needs exactly one dimension and no partitionBy");
            }
            Target target = target(t.field(), t.aggregation());
            Source source = target.source() != null ? target.source() : Source.item(measureItem(target.aggregated()));
            top = new AnalyticStatement.Top(source, List.copyOf(partition), t.direction() != TopDirection.BOTTOM,
                    bind(t.n()).substring(1), others, others ? bind("Others").substring(1) : null);
            if (others) {
                for (int i = 1; i < columns.size(); i++) {
                    if (sources.get(i).combine() == null) {
                        warnings.add("'" + columns.get(i).label() + "' has no value in the Others row: it cannot be "
                                + "combined from the groups");
                    }
                }
                ResultColumn first = columns.getFirst();
                othersAsText = first.dataType() != DataKind.TEXT;
                columns.set(0, new ResultColumn(first.name(), first.label(), first.role(), DataKind.TEXT,
                        FieldFormat.TEXT, first.masked(), first.field(), first.aggregation(), first.timeGrain()));
            }
            return null;
        }

        /**
         * A measure of the query ({@code source} set) or another aggregated value ({@code expression} and
         * {@code aggregated} only).
         */
        private record Target(Source source, String expression, DataKind kind, Aggregated aggregated) {
        }

        private Target target(String field, Aggregation aggregation) {
            if (field != null && aggregation == null) {
                for (int i = 0; i < columns.size(); i++) {
                    if (columns.get(i).name().equals(field)) {
                        if (i < dimensionCount) {
                            throw bad("NOT_A_MEASURE", "'" + field + "' is a dimension; HAVING and topN work on "
                                    + "measures");
                        }
                        return target(i);
                    }
                }
            }
            Aggregated a = aggregated(field, aggregation);
            for (int i = dimensionCount; i < columns.size(); i++) {
                if (columns.get(i).name().equals(a.column().name())) {
                    return target(i);
                }
            }
            return new Target(null, a.expression(), a.column().dataType(), a);
        }

        private Target target(int column) {
            Source s = sources.get(column).source();
            return new Target(s, s.window() >= 0 ? null : items.get(s.item()), columns.get(column).dataType(), null);
        }

        // ---- sorting ------------------------------------------------------------------------------------------

        private List<AnalyticStatement.SortKey> sortKeys(QueryDefinition q) {
            List<AnalyticStatement.SortKey> keys = new ArrayList<>();
            for (int k = 0; k < q.sort().size(); k++) {
                Sort s = q.sort().get(k);
                String path = "sort[" + k + "]";
                if (s == null || s.field() == null) {
                    throw error(HttpStatus.BAD_REQUEST, "INVALID_SORT", "Every sort needs a field", path);
                }
                int index = -1;
                for (int i = 0; i < columns.size() && index < 0; i++) {
                    if (columns.get(i).name().equals(s.field())) {
                        index = i;
                    }
                }
                for (int i = 0; i < columns.size() && index < 0; i++) {
                    if (s.field().equals(columns.get(i).field())) {
                        index = i;
                    }
                }
                if (index < 0) {
                    throw error(HttpStatus.BAD_REQUEST, "INVALID_SORT", "Sort field '"
                            + DatasetResolver.shorten(s.field()) + "' is not a dimension or measure of the query", path);
                }
                keys.add(new AnalyticStatement.SortKey(index, s.direction() == QueryDefinition.Direction.DESC));
            }
            return keys;
        }

        /** One sort key over result column {@code c<index>}, empty values last in both directions. */
        private String orderItem(int index, boolean desc) {
            return AnalyticStatement.order(dialect, dialect.quote("c" + index), desc);
        }

        // ---- joins and security -------------------------------------------------------------------------------

        private void closeOverParents() {
            for (String alias : List.copyOf(needed)) {
                DatasetTable t = dataset.table(alias).orElseThrow();
                while (!t.base()) {
                    needed.add(t.parentAlias());
                    t = dataset.table(t.parentAlias()).orElseThrow();
                }
            }
        }

        private void requireActive(String alias) {
            DatasetTable t = dataset.table(alias).orElseThrow();
            if (!t.active() || !plans.containsKey(alias)) {
                throw error(HttpStatus.CONFLICT, "SOURCE_CHANGED", "The dataset uses " + t.qualifiedName()
                        + ", which no longer exists in the source. Update the dataset.", null);
            }
        }

        /** Joining over a key the user may not see would reveal it through the related rows. */
        private void checkJoinKeys() {
            for (String alias : needed) {
                DatasetTable t = dataset.table(alias).orElseThrow();
                if (t.base()) {
                    continue;
                }
                for (JoinColumn c : t.joinColumns()) {
                    checkKey(t.parentAlias(), c.parentColumn(), t);
                    checkKey(t.alias(), c.childColumn(), t);
                }
                for (RangeCondition r : t.rangeConditions()) {
                    checkKey(t.parentAlias(), r.parentColumn(), t);
                    for (String column : r.childColumns()) {
                        checkKey(t.alias(), column, t);
                    }
                }
            }
        }

        /**
         * A FULL-joined table must be a leaf joined on key columns (the dataset resolver enforces it; checked again
         * for datasets saved otherwise), on an engine that has FULL joins. It and its parent are then pre-filtered.
         */
        private void prepareFullJoins() {
            for (String alias : needed) {
                DatasetTable t = dataset.table(alias).orElseThrow();
                if (t.joinType() != JoinType.FULL) {
                    continue;
                }
                if (!dialect.supportsFullOuterJoin()) {
                    throw error(HttpStatus.BAD_REQUEST, "JOIN_NOT_SUPPORTED", "'" + alias + "' is FULL OUTER joined, "
                            + "which " + dialect.name() + " does not support. Change it to a LEFT join.", null);
                }
                if (!dataset.children(alias).isEmpty() || t.rangeJoin() || t.joinColumns().isEmpty()) {
                    throw error(HttpStatus.BAD_REQUEST, "INVALID_JOIN", "'" + alias + "' is FULL OUTER joined, so it "
                            + "must join on key columns only and no table may join to it. Update the dataset.", null);
                }
                prefiltered.add(alias);
                prefiltered.add(t.parentAlias());
            }
        }

        private void checkKey(String alias, String column, DatasetTable join) {
            TableAccessPlan plan = plans.get(alias);
            if (plan == null) {
                return;
            }
            boolean hidden = plan.hiddenColumns().contains(column);
            boolean masked = plan.columns().stream().anyMatch(c -> c.name().equals(column) && c.masked());
            if (hidden || masked) {
                throw error(HttpStatus.FORBIDDEN, "JOIN_KEY_RESTRICTED", "The join of '" + join.alias() + "' uses "
                        + dataset.table(alias).orElseThrow().qualifiedName() + "." + column + ", which is "
                        + (hidden ? "hidden" : "masked") + " for you, so fields of '" + join.alias()
                        + "' cannot be used", null);
            }
        }

        private String from(DatasetTable table) {
            StringBuilder sql = new StringBuilder(prefiltered.contains(table.alias()) ? filteredRef(table)
                    : tableRef(table));
            for (DatasetTable child : dataset.children(table.alias())) {
                if (!scope.contains(child.alias())) {
                    continue;
                }
                boolean nested = dataset.children(child.alias()).stream().anyMatch(c -> scope.contains(c.alias()));
                String inner = from(child);
                sql.append(switch (child.joinType()) {
                    case INNER, CROSS -> " join ";
                    case LEFT -> " left join ";
                    case FULL -> " full join ";
                }).append(nested ? "(" + inner + ")" : inner).append(" on ").append(joinCondition(child));
            }
            return sql.toString();
        }

        /**
         * The table as a derived table of the rows and columns the user may read: its row restriction (and the
         * semi-joins of its restricted children) applied inside, hidden columns left out. Its columns keep their
         * names and the derived table keeps the table's SQL alias, so the rest of the query reads it unchanged.
         */
        private String filteredRef(DatasetTable table) {
            String alias = sqlAliases.get(table.alias());
            TableAccessPlan plan = plans.get(table.alias());
            List<String> conditions = new ArrayList<>();
            addSecurity(conditions, table);
            Set<String> columns = new LinkedHashSet<>();
            plan.columns().forEach(c -> columns.add(c.name()));
            columns.addAll(keyColumns(table));
            columns.removeAll(plan.hiddenColumns());
            List<String> select = columns.stream().map(c -> dialect.column(alias, c)).toList();
            return "(select " + (select.isEmpty() ? "1 as " + dialect.quote("_") : String.join(", ", select))
                    + " from " + tableRef(table)
                    + (conditions.isEmpty() ? "" : " where " + String.join(" and ", conditions)) + ")"
                    + dialect.aliasAs(alias);
        }

        /** Columns of the table that its own join and the joins of its needed children compare. */
        private Set<String> keyColumns(DatasetTable table) {
            Set<String> keys = new LinkedHashSet<>();
            table.joinColumns().forEach(c -> keys.add(c.childColumn()));
            table.rangeConditions().forEach(r -> keys.addAll(r.childColumns()));
            for (DatasetTable child : dataset.children(table.alias())) {
                if (scope.contains(child.alias())) {
                    child.joinColumns().forEach(c -> keys.add(c.parentColumn()));
                    child.rangeConditions().forEach(r -> keys.add(r.parentColumn()));
                }
            }
            return keys;
        }

        private String tableRef(DatasetTable table) {
            TableAccessPlan plan = plans.get(table.alias());
            if (plan != null && plan.virtual()) {
                return SecuredQueryBuilder.relation(plan, dialect, sqlAliases.get(table.alias()));
            }
            return dialect.table(table.schema(), table.table()) + dialect.aliasAs(sqlAliases.get(table.alias()));
        }

        /**
         * Key equality and range conditions, plus the joined table's own row security and that of restricted tables
         * it needs (unless it is pre-filtered). A CROSS join without row security joins on a true condition.
         */
        private String joinCondition(DatasetTable child) {
            List<String> parts = keyConditions(child);
            if (!prefiltered.contains(child.alias())) {
                addSecurity(parts, child);
            }
            return parts.isEmpty() ? dialect.trueCondition() : String.join(" and ", parts);
        }

        /** The join's column comparisons: key equality, then range conditions. */
        private List<String> keyConditions(DatasetTable child) {
            List<String> parts = new ArrayList<>();
            String parent = sqlAliases.get(child.parentAlias());
            String self = sqlAliases.get(child.alias());
            for (JoinColumn c : child.joinColumns()) {
                parts.add(dialect.column(parent, c.parentColumn()) + " = " + dialect.column(self, c.childColumn()));
            }
            for (RangeCondition r : child.rangeConditions()) {
                parts.add(range(dialect.column(parent, r.parentColumn()), r, self));
            }
            return parts;
        }

        /**
         * {@code value <op> child.column}; BETWEEN as {@code value >= start and (end is null or value < end)}
         * ({@code <=} for an inclusive end): a NULL end is open-ended, a NULL start never matches.
         */
        private String range(String value, RangeCondition r, String self) {
            String c = dialect.column(self, r.childColumn());
            return switch (r.operator()) {
                case LT -> value + " < " + c;
                case LTE -> value + " <= " + c;
                case GT -> value + " > " + c;
                case GTE -> value + " >= " + c;
                case BETWEEN -> {
                    String end = dialect.column(self, r.childEndColumn());
                    yield "(" + value + " >= " + c + " and (" + end + " is null or " + value
                            + (Boolean.TRUE.equals(r.endInclusive()) ? " <= " : " < ") + end + "))";
                }
            };
        }

        /** Adds the table's row restriction and the semi-joins for its restricted, unneeded inner children. */
        private void addSecurity(List<String> conditions, DatasetTable table) {
            TableAccessPlan plan = plans.get(table.alias());
            String restriction = SecuredQueryBuilder.whereClause(plan, sqlAliases.get(table.alias()), params, dialect);
            secured.add(table.alias());
            if (!dialect.trueCondition().equals(restriction)) {
                conditions.add(restriction);
            }
            for (DatasetTable child : dataset.children(table.alias())) {
                if (!scope.contains(child.alias()) && child.joinType().mandatory() && restricts(child)) {
                    conditions.add(semiJoin(child));
                }
            }
        }

        /** Whether an inner-joined table, or an inner-joined table below it, carries a row restriction. */
        private boolean restricts(DatasetTable table) {
            if (!table.active() || !plans.containsKey(table.alias())) {
                throw error(HttpStatus.CONFLICT, "SOURCE_CHANGED", "The dataset joins " + table.qualifiedName()
                        + ", which no longer exists in the source. Update the dataset.", null);
            }
            TableAccessPlan plan = plans.get(table.alias());
            if (plan.noRows() || !plan.rowFilters().isEmpty()) {
                return true;
            }
            return dataset.children(table.alias()).stream()
                    .anyMatch(c -> c.joinType().mandatory() && restricts(c));
        }

        private String semiJoin(DatasetTable child) {
            List<String> inner = keyConditions(child);
            addSecurity(inner, child);
            return "exists (select 1 from " + tableRef(child) + " where "
                    + (inner.isEmpty() ? dialect.trueCondition() : String.join(" and ", inner)) + ")";
        }

        /**
         * When a table the result cannot do without (the base, an inner-joined table, or a restricted table it
         * semi-joins) leaves the user no rows, nothing needs to run. Outer-joined tables only blank their fields.
         */
        private String noRowsReason() {
            String reason = mandatoryNoRows(dataset.base());
            if (reason != null) {
                return reason;
            }
            for (String alias : needed) {
                DatasetTable t = dataset.table(alias).orElseThrow();
                if (!t.base() && plans.get(alias).noRows() && !mandatory(t)) {
                    warnings.add("You may not see any rows of " + t.qualifiedName() + " ('" + alias + "'), so its "
                            + "fields are empty");
                }
            }
            return null;
        }

        private String mandatoryNoRows(DatasetTable table) {
            TableAccessPlan plan = plans.get(table.alias());
            if (plan.noRows()) {
                return plan.noRowsReason() + " (" + table.qualifiedName() + ")";
            }
            for (DatasetTable child : dataset.children(table.alias())) {
                if (child.joinType().mandatory() && (needed.contains(child.alias()) || restricts(child))) {
                    String reason = mandatoryNoRows(child);
                    if (reason != null) {
                        return reason;
                    }
                }
            }
            return null;
        }

        private boolean mandatory(DatasetTable table) {
            DatasetTable t = table;
            while (!t.base()) {
                if (!t.joinType().mandatory()) {
                    return false;
                }
                t = dataset.table(t.parentAlias()).orElseThrow();
            }
            return true;
        }

        private List<AppliedRowFilter> appliedRowFilters() {
            List<AppliedRowFilter> applied = new ArrayList<>();
            for (DatasetTable t : dataset.tables()) {
                if (!secured.contains(t.alias())) {
                    continue;
                }
                for (RowFilter f : plans.get(t.alias()).rowFilters()) {
                    applied.add(new AppliedRowFilter(t.qualifiedName(), f.column(), f.attribute(),
                            f.values().subList(0, Math.min(20, f.values().size())), f.values().size()));
                }
            }
            return applied;
        }

        // ---- fan-out ------------------------------------------------------------------------------------------

        /**
         * A SUM, AVG or COUNT over a table on the "one" side of a joined one-to-many relationship counts each of its
         * rows once per matching row on the "many" side. MIN, MAX and COUNT_DISTINCT are not affected. How many rows
         * a range join matches cannot be known, and a CROSS join repeats the rows of both sides, so for those two
         * measures on either side always get the warning. In a multi-fact query each aggregate is checked against
         * the tables of its own branch.
         */
        private void fanOutWarnings() {
            for (FanOut fanOut : fanOuts) {
                MultiFact.Repeat repeat = null;
                if (plan == null) {
                    repeat = fact.repeat(fanOut.tables(), needed);
                } else {
                    for (int k : unitsOf(measureItems.get(fanOut.item()))) {
                        MultiFact.Branch branch = plan.branches().get(plan.branchOf()[k]);
                        repeat = fact.repeat(units.get(k).fan(), branch.scope());
                        if (repeat != null) {
                            break;
                        }
                    }
                }
                if (repeat != null) {
                    warnings.add("'" + fanOut.label() + "' may be overstated: each row of '" + repeat.table()
                            + "' is repeated for every matching row of '" + repeat.many() + "'. Use COUNT_DISTINCT, "
                            + "MIN or MAX, or drop the fields of '" + repeat.many() + "' from this query.");
                }
            }
        }

        // ---- multi-fact queries -------------------------------------------------------------------------------

        /**
         * Decides whether the query is one aggregate per fact branch ({@link MultiFact}). Then every HAVING value
         * becomes a stage-1 item, so the conditions can run on the combined rows.
         */
        private void planBranches() {
            new java.util.TreeMap<>(measureItems).values().forEach(this::addUnits);
            for (Having h : havingTargets) {
                if (h.target().source() == null) {
                    addUnits(h.target().aggregated());
                }
            }
            if (units.isEmpty()) {
                return;
            }
            MultiFact.Plan candidate = fact.plan(dimensionTables, units, filterTables);
            if (candidate == null) {
                return;
            }
            if (!prefiltered.isEmpty()) {
                warnings.add("The measures come from several one-to-many tables, so they would be added up per table, "
                        + "but this query uses a FULL join, which that does not support: they are added up over "
                        + "all joined rows.");
                return;
            }
            plan = candidate;
            for (Having h : havingTargets) {
                Target t = h.target();
                int item = t.source() != null ? t.source().item() : measureItem(t.aggregated());
                combinedHaving.add(h.template().replace(VALUE, combinedValue(item)));
            }
        }

        /** Registers the aggregates a measure is computed from: itself, or each aggregate of its formula. */
        private void addUnits(Aggregated a) {
            if (a.formula() == null) {
                addUnit(new MultiFact.Unit(a.expression(), a.tables(), a.fanTables(), a.column().dataType(),
                        a.counting()));
                return;
            }
            for (FormulaCompiler.Aggregate g : a.formula().aggregates()) {
                Set<String> tables = new LinkedHashSet<>(g.tables());
                if (g.countsRows()) {
                    tables.add(dataset.base().alias());
                }
                addUnit(new MultiFact.Unit(g.sql(), Set.copyOf(tables), g.additive() ? Set.copyOf(tables) : Set.of(),
                        g.type() == null ? DataKind.TEXT : g.type(), g.counting()));
            }
        }

        private void addUnit(MultiFact.Unit unit) {
            if (!unitIndex.containsKey(unit.sql())) {
                unitIndex.put(unit.sql(), units.size());
                units.add(unit);
            }
        }

        private List<Integer> unitsOf(Aggregated a) {
            if (a.formula() == null) {
                return List.of(unitIndex.get(a.expression()));
            }
            return a.formula().aggregates().stream().map(g -> unitIndex.get(g.sql())).distinct().toList();
        }

        /**
         * The FROM, row security and semi-joins of each branch, written once: they bind the row policies'
         * values, and the look-back aggregates reuse them.
         */
        private void writeBranches() {
            for (MultiFact.Branch branch : plan.branches()) {
                scope = branch.scope();
                String from = from(dataset.base());
                List<String> secure = new ArrayList<>();
                addSecurity(secure, dataset.base());
                Map<Integer, Integer> existsOf = new HashMap<>();
                List<String> exists = new ArrayList<>();
                for (MultiFact.Exists e : branch.exists()) {
                    scope = e.tables();
                    DatasetTable root = dataset.table(e.root()).orElseThrow();
                    String inner = from(root);
                    List<String> where = keyConditions(root);
                    addSecurity(where, root);
                    e.filters().forEach(i -> {
                        where.add(conditions.get(i));
                        existsOf.put(i, exists.size());
                    });
                    exists.add("exists (select 1 from " + inner + " where " + String.join(" and ", where) + ")");
                }
                scope = needed;
                branchSql.add(new BranchSql(from, secure, existsOf, exists));
            }
        }

        /**
         * One aggregate per branch, each with every dimension and every aggregate of the query (NULL where another
         * branch computes it), stacked with UNION ALL and grouped by the dimensions: GROUP BY matches NULL dimension
         * values too, and a group that only one branch has keeps NULL (or 0 for counts) for the others. The result has
         * the columns of the single statement ({@code a<i>}), with aggregate formulas computed from their parts, and
         * HAVING applies to the combined rows.
         */
        private String combined(List<Cond> conds) {
            List<String> parts = new ArrayList<>();
            for (int b = 0; b < plan.branches().size(); b++) {
                parts.add(branch(b, conds));
            }
            List<String> select = new ArrayList<>();
            List<String> groups = new ArrayList<>();
            for (int i = 0; i < dimensionCount; i++) {
                String column = dialect.column("u", "a" + i);
                select.add(column + " as " + dialect.quote("a" + i));
                groups.add(column);
            }
            for (int i = dimensionCount; i < items.size(); i++) {
                select.add(combinedValue(i) + " as " + dialect.quote("a" + i));
            }
            StringBuilder sql = new StringBuilder("select ").append(String.join(", ", select)).append(" from (")
                    .append(String.join(" union all ", parts)).append(")").append(dialect.aliasAs("u"));
            if (!groups.isEmpty()) {
                sql.append(" group by ").append(String.join(", ", groups));
            }
            if (!combinedHaving.isEmpty()) {
                sql.append(" having ").append(String.join(" and ", combinedHaving));
            }
            return sql.toString();
        }

        /** Branch {@code b}: the dimensions as {@code a<i>}, its aggregates as {@code v<k>}, NULL for the others. */
        private String branch(int b, List<Cond> conds) {
            BranchSql written = branchSql.get(b);
            List<String> select = new ArrayList<>();
            for (int i = 0; i < dimensionCount; i++) {
                select.add(items.get(i) + " as " + dialect.quote("a" + i));
            }
            for (int k = 0; k < units.size(); k++) {
                int owner = plan.branchOf()[k];
                // Typed in the first branch when neither of the first two computes it (see SqlDialect.typedNull).
                String value = owner == b ? units.get(k).sql()
                        : b == 0 && owner >= 2 ? dialect.typedNull(units.get(k).kind()) : "null";
                select.add(value + " as " + dialect.quote("v" + k));
            }
            List<String> where = new ArrayList<>(written.secure());
            Set<Integer> semiJoins = new HashSet<>();
            for (Cond c : conds) {
                Integer exists = c.filter() < 0 ? null : written.existsOf().get(c.filter());
                if (exists == null) {
                    where.add(c.sql());
                } else if (semiJoins.add(exists)) {
                    where.add(written.exists().get(exists));
                }
            }
            return grouped(select, written.from(), where, List.of());
        }

        /** Stage-1 item {@code i} over the stacked branch rows. */
        private String combinedValue(int i) {
            Aggregated a = measureItems.get(i);
            if (a.formula() == null) {
                return combine(unitIndex.get(a.expression()));
            }
            String sql = a.formula().sql();
            List<FormulaCompiler.Aggregate> parts = new ArrayList<>(a.formula().aggregates());
            parts.sort((x, y) -> y.sql().length() - x.sql().length());
            for (FormulaCompiler.Aggregate g : parts) {
                sql = sql.replace(g.sql(), combine(unitIndex.get(g.sql())));
            }
            return sql;
        }

        /** The one value a group has for aggregate {@code k}; a count is 0 in a group its branch does not have. */
        private String combine(int k) {
            String value = "max(" + dialect.column("u", "v" + k) + ")";
            return units.get(k).counting() ? "coalesce(" + value + ", 0)" : value;
        }

        // ---- errors -------------------------------------------------------------------------------------------

        /** Runs one part of the compilation; its errors are placed at {@code path}. */
        private <T> T at(String path, Supplier<T> work) {
            try {
                return work.get();
            } catch (ApiErrorsException e) {
                throw e.withPath(path);
            } catch (ApiException e) {
                throw error(e.status(), switch (e.status()) {
                    case FORBIDDEN -> "ACCESS_DENIED";
                    case CONFLICT -> "SOURCE_CHANGED";
                    default -> "INVALID_VALUE";
                }, e.getMessage(), path);
            }
        }
    }

    static FieldFormat defaultFormat(DataKind kind) {
        return switch (kind) {
            case NUMBER -> FieldFormat.NUMBER;
            case DATE, TIMESTAMP -> FieldFormat.DATE;
            case TEXT, BOOLEAN -> FieldFormat.TEXT;
        };
    }

    /** {@code gross_margin} as "Gross Margin". */
    static String humanize(String name) {
        StringBuilder label = new StringBuilder();
        for (String word : name.split("_")) {
            if (!word.isEmpty()) {
                label.append(label.isEmpty() ? "" : " ").append(capitalize(word));
            }
        }
        return label.toString();
    }

    static String escapeLike(String value) {
        return PostgresDialect.INSTANCE.escapeLike(value);
    }

    private static String capitalize(String text) {
        return text.isEmpty() ? text : Character.toUpperCase(text.charAt(0)) + text.substring(1);
    }

    private static ApiErrorsException bad(String code, String message) {
        return error(HttpStatus.BAD_REQUEST, code, message, null);
    }

    private static ApiErrorsException error(HttpStatus status, String code, String message, String path) {
        return new ApiErrorsException(status, new ApiError(code, message, path, null, null, null));
    }
}
