package com.easybi.query;

import com.easybi.access.AccessPlanner.PlannedColumn;
import com.easybi.access.AccessPlanner.RowFilter;
import com.easybi.access.AccessPlanner.TableAccessPlan;
import com.easybi.access.SecuredQueryBuilder;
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
import com.easybi.dataset.DatasetResolver;
import com.easybi.query.QueryDefinition.Dimension;
import com.easybi.query.QueryDefinition.Filter;
import com.easybi.query.QueryDefinition.Measure;
import com.easybi.query.QueryDefinition.Operator;
import com.easybi.query.QueryDefinition.Sort;
import com.easybi.query.QueryDefinition.TimeGrain;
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
import java.util.function.IntFunction;
import org.springframework.http.HttpStatus;

/**
 * Compiles a {@link QueryDefinition} against a dataset into one parameterized, read-only SELECT, with the caller's
 * access plan of every table applied. Pure: no database access, so every rule here is unit-tested.
 *
 * <p>Rules that keep the result correct and governed:
 * <ul>
 *   <li>Identifiers come only from the dataset model and catalog and are quoted; every value is a bound parameter.
 *       Fields are referenced by dataset field name only.</li>
 *   <li>Only tables the query needs are joined (the tables of its fields and their path to the base table).</li>
 *   <li>Row security of the base table goes in WHERE; that of a joined table in the ON clause of its own join, so an
 *       outer join can never bring back rows the user may not see (they come back as empty values instead). Joins
 *       below an outer join are nested, so an inner join there cannot cut rows of the outer side.</li>
 *   <li>A row-restricted table that the dataset joins INNER but the query does not need still restricts the
 *       result, as a semi-join (EXISTS), so dropping a field never widens what a user sees and adds no fan-out.</li>
 *   <li>Hidden columns cannot be used at all. Masked columns show only in masked form (in grouping, filtering and
 *       sorting alike) and can only be counted. Joins over hidden or masked key columns are refused.</li>
 *   <li>Measures that a one-to-many join would repeat (fan-out) produce a warning in the result.</li>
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

    public record ResultColumn(String name, String label, FieldRole role, DataKind dataType, FieldFormat format,
                               boolean masked, String field, Aggregation aggregation, TimeGrain timeGrain) {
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
        return new Compilation(dataset, plans, today, dialect).compile(definition);
    }

    private static final class Compilation {

        private final Dataset dataset;
        private final Map<String, TableAccessPlan> plans;
        private final LocalDate today;
        private final SqlDialect dialect;
        private final Map<String, String> sqlAliases = new HashMap<>();
        private final Map<String, Object> params = new LinkedHashMap<>();
        private final Set<String> needed = new LinkedHashSet<>();
        private final Set<String> maskedFields = new LinkedHashSet<>();
        private final List<String> warnings = new ArrayList<>();
        private final List<String> select = new ArrayList<>();
        private final List<String> groupExpressions = new ArrayList<>();
        private final List<ResultColumn> columns = new ArrayList<>();
        private final List<String> measureTables = new ArrayList<>();
        private final List<String> conditions = new ArrayList<>();
        private final Set<String> secured = new LinkedHashSet<>();

        Compilation(Dataset dataset, Map<String, TableAccessPlan> plans, LocalDate today, SqlDialect dialect) {
            this.dataset = dataset;
            this.plans = plans;
            this.today = today;
            this.dialect = dialect;
            for (int i = 0; i < dataset.tables().size(); i++) {
                sqlAliases.put(dataset.tables().get(i).alias(), "t" + i);
            }
        }

        Compiled compile(QueryDefinition q) {
            int limit = validateShape(q);
            needed.add(dataset.base().alias());
            q.dimensions().forEach(this::dimension);
            q.measures().forEach(this::measure);
            Set<String> names = new HashSet<>();
            for (ResultColumn c : columns) {
                if (!names.add(c.name())) {
                    throw bad("'" + c.name() + "' appears twice in the query");
                }
            }
            q.filters().forEach(f -> conditions.add(filter(f)));
            List<String> orderBy = orderBy(q);
            closeOverParents();
            checkJoinKeys();
            needed.forEach(this::requireActive);

            String noRowsReason = noRowsReason();
            String from = from(dataset.base());
            List<String> where = new ArrayList<>();
            addSecurity(where, dataset.base());
            where.addAll(conditions);
            fanOutWarnings();

            AppliedSecurity security = new AppliedSecurity(appliedRowFilters(), List.copyOf(maskedFields),
                    noRowsReason != null, noRowsReason);
            if (noRowsReason != null) {
                return new Compiled(null, Map.of(), columns, warnings, security, limit, Set.copyOf(needed));
            }
            StringBuilder sql = new StringBuilder("select ").append(String.join(", ", select))
                    .append(" from ").append(from);
            if (!where.isEmpty()) {
                sql.append(" where ").append(String.join(" and ", where));
            }
            int dimensions = q.dimensions().size();
            if (dimensions > 0) {
                List<String> groups = new ArrayList<>();
                for (int i = 1; i <= dimensions; i++) {
                    groups.add(dialect.supportsPositionalGroupBy() ? String.valueOf(i) : groupExpressions.get(i - 1));
                }
                sql.append(" group by ").append(String.join(", ", groups));
            }
            String statement = sql.toString();
            if (!orderBy.isEmpty()) {
                // Without NULLS LAST the sort keys need expressions over the result columns: sort a derived table.
                statement = dialect.supportsNullsLast() ? statement + " order by " + String.join(", ", orderBy)
                        : "select * from (" + statement + ") " + dialect.quote("q") + " order by "
                                + String.join(", ", orderBy);
            }
            params.put("limit", limit + 1);
            return new Compiled(dialect.limit(statement, "limit"), params, columns, warnings, security, limit,
                    Set.copyOf(needed));
        }

        // ---- shape --------------------------------------------------------------------------------------------

        private int validateShape(QueryDefinition q) {
            if (q.dimensions().isEmpty() && q.measures().isEmpty()) {
                throw bad("Choose at least one dimension or measure");
            }
            if (q.dimensions().size() > MAX_ITEMS || q.measures().size() > MAX_ITEMS) {
                throw bad("A query can have at most " + MAX_ITEMS + " dimensions and " + MAX_ITEMS + " measures");
            }
            if (q.filters().size() > MAX_FILTERS) {
                throw bad("A query can have at most " + MAX_FILTERS + " filters");
            }
            if (q.sort().size() > MAX_SORT) {
                throw bad("A query can sort by at most " + MAX_SORT + " columns");
            }
            int limit = q.limit() == null ? DEFAULT_LIMIT : q.limit();
            if (limit < 1 || limit > MAX_LIMIT) {
                throw bad("The row limit must be between 1 and " + MAX_LIMIT);
            }
            return limit;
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

        private UsableField usable(String name) {
            if (name == null || name.isBlank()) {
                throw bad("A field name is missing");
            }
            DatasetField field = dataset.field(name).orElseThrow(() ->
                    bad("The dataset has no field '" + DatasetResolver.shorten(name) + "'"));
            DatasetTable table = dataset.table(field.tableAlias()).orElseThrow();
            if (!table.active() || !field.columnExists()) {
                throw new ApiException(HttpStatus.CONFLICT, "Field '" + name + "' uses " + table.qualifiedName()
                        + "." + field.column() + ", which no longer exists in the source. Update the dataset.");
            }
            TableAccessPlan plan = plans.get(table.alias());
            if (plan == null || plan.hiddenColumns().contains(field.column())) {
                throw new ApiException(HttpStatus.FORBIDDEN, "You do not have access to field '" + name + "'");
            }
            PlannedColumn column = plan.columns().stream().filter(c -> c.name().equals(field.column())).findFirst()
                    .orElseThrow(() -> new ApiException(HttpStatus.CONFLICT, "Field '" + name
                            + "' uses a column the source no longer has. Update the dataset."));
            needed.add(table.alias());
            if (column.masked()) {
                maskedFields.add(name);
            }
            return new UsableField(field, column, sqlAliases.get(table.alias()));
        }

        private void dimension(Dimension d) {
            if (d == null) {
                throw bad("A dimension is empty");
            }
            UsableField u = usable(d.field());
            DatasetField f = u.field();
            if (d.timeGrain() == null) {
                groupExpressions.add(u.visible(dialect));
                select.add(u.visible(dialect) + " as " + nextColumn());
                columns.add(new ResultColumn(f.name(), f.label(), FieldRole.DIMENSION,
                        u.masked() ? DataKind.TEXT : f.dataType(), u.masked() ? FieldFormat.TEXT : f.format(),
                        u.masked(), f.name(), null, null));
                return;
            }
            if (u.masked()) {
                throw new ApiException(HttpStatus.FORBIDDEN, "Field '" + f.name() + "' is masked for you, so it "
                        + "cannot be grouped by date");
            }
            if (!f.dataType().temporal()) {
                throw bad("A time grain needs a date or timestamp field; '" + f.name() + "' is "
                        + f.dataType().name().toLowerCase(Locale.ROOT));
            }
            String grain = d.timeGrain().name().toLowerCase(Locale.ROOT);
            String truncated = dialect.timeGrain(d.timeGrain(), u.raw(dialect));
            groupExpressions.add(truncated);
            select.add(truncated + " as " + nextColumn());
            columns.add(new ResultColumn(f.name() + "__" + grain, f.label() + " (" + capitalize(grain) + ")",
                    FieldRole.DIMENSION, DataKind.DATE, FieldFormat.DATE, false, f.name(), null, d.timeGrain()));
        }

        private void measure(Measure m) {
            if (m == null) {
                throw bad("A measure is empty");
            }
            if (m.field() == null) {
                if (m.aggregation() != null && m.aggregation() != Aggregation.COUNT) {
                    throw bad("A measure without a field can only COUNT rows");
                }
                select.add("count(*) as " + nextColumn());
                columns.add(new ResultColumn("row_count", "Row Count", FieldRole.MEASURE, DataKind.NUMBER,
                        FieldFormat.NUMBER, false, null, Aggregation.COUNT, null));
                measureTables.add(dataset.base().alias());
                return;
            }
            UsableField u = usable(m.field());
            DatasetField f = u.field();
            Aggregation aggregation = m.aggregation() != null ? m.aggregation()
                    : f.aggregation() != Aggregation.NONE ? f.aggregation() : Aggregation.COUNT;
            if (aggregation == Aggregation.NONE) {
                throw bad("Measure '" + f.name() + "' needs an aggregation");
            }
            if (u.masked() && aggregation != Aggregation.COUNT && aggregation != Aggregation.COUNT_DISTINCT) {
                throw new ApiException(HttpStatus.FORBIDDEN, "Field '" + f.name() + "' is masked for you; it can "
                        + "only be counted (COUNT or COUNT_DISTINCT)");
            }
            DatasetResolver.checkAggregation(f.name(), aggregation, f.dataType());
            String column = u.raw(dialect);
            String expression = switch (aggregation) {
                case SUM -> "sum(" + column + ")";
                case AVG -> dialect.avg(column);
                case MIN -> "min(" + column + ")";
                case MAX -> "max(" + column + ")";
                case COUNT -> "count(" + column + ")";
                case COUNT_DISTINCT -> "count(distinct " + column + ")";
                case NONE -> throw new IllegalStateException();
            };
            select.add(expression + " as " + nextColumn());
            boolean counting = aggregation == Aggregation.COUNT || aggregation == Aggregation.COUNT_DISTINCT;
            String agg = aggregation.name().toLowerCase(Locale.ROOT);
            String label = aggregation == f.aggregation() ? f.label()
                    : capitalize(agg.replace('_', ' ')) + " of " + f.label();
            columns.add(new ResultColumn(f.name() + "__" + agg, label, FieldRole.MEASURE,
                    counting || aggregation == Aggregation.SUM || aggregation == Aggregation.AVG ? DataKind.NUMBER
                            : f.dataType(),
                    counting ? FieldFormat.NUMBER : f.format(), false, f.name(), aggregation, null));
            measureTables.add(aggregation == Aggregation.SUM || aggregation == Aggregation.AVG
                    || aggregation == Aggregation.COUNT ? f.tableAlias() : null);
        }

        private String nextColumn() {
            return dialect.quote("c" + select.size());
        }

        // ---- filters ------------------------------------------------------------------------------------------

        private String filter(Filter f) {
            if (f == null || f.operator() == null) {
                throw bad("Every filter needs a field and an operator");
            }
            UsableField u = usable(f.field());
            String name = u.field().name();
            String e = u.visible(dialect);
            List<String> texts = values(name, f);
            // Masked fields are compared in their masked (text) form.
            DataKind kind = u.masked() ? DataKind.TEXT : u.field().dataType();
            IntFunction<Object> value = i -> dialect.bind(texts.get(i), kind);
            return switch (f.operator()) {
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
                case RELATIVE_DATE -> relativeDate(u, texts.getFirst());
            };
        }

        private String relativeDate(UsableField u, String value) {
            String name = u.field().name();
            if (u.masked()) {
                throw new ApiException(HttpStatus.FORBIDDEN, "Field '" + name + "' is masked for you, so it cannot "
                        + "be filtered by date");
            }
            if (!u.field().dataType().temporal()) {
                throw bad("RELATIVE_DATE needs a date or timestamp field; '" + name + "' is not one");
            }
            RelativeDates.Period period;
            try {
                period = RelativeDates.Period.valueOf(value);
            } catch (IllegalArgumentException e) {
                throw bad("Unknown relative date '" + DatasetResolver.shorten(value) + "'. Use one of "
                        + List.of(RelativeDates.Period.values()));
            }
            RelativeDates.Range range = RelativeDates.range(period, today);
            return "(" + u.raw(dialect) + " >= " + bind(dialect.bindDate(range.from())) + " and " + u.raw(dialect)
                    + " < " + bind(dialect.bindDate(range.to())) + ")";
        }

        /** Checks the number and kind of values for the operator and returns them as text. */
        private static List<String> values(String field, Filter f) {
            int n = f.values().size();
            boolean ok = switch (f.operator()) {
                case IS_NULL, IS_NOT_NULL -> n == 0;
                case IN, NOT_IN -> n >= 1 && n <= MAX_VALUES;
                case BETWEEN -> n == 2;
                default -> n == 1;
            };
            if (!ok) {
                String expected = switch (f.operator()) {
                    case IS_NULL, IS_NOT_NULL -> "no values";
                    case IN, NOT_IN -> "between 1 and " + MAX_VALUES + " values";
                    case BETWEEN -> "two values";
                    default -> "exactly one value";
                };
                throw bad("The " + f.operator() + " filter on '" + field + "' needs " + expected);
            }
            List<String> texts = new ArrayList<>(n);
            for (Object value : f.values()) {
                texts.add(text(field, value));
            }
            return texts;
        }

        private static String text(String field, Object value) {
            String text = switch (value) {
                case null -> throw bad("A filter value on '" + field + "' is empty; use IS_NULL to match empty values");
                case String s -> s;
                case Boolean b -> b.toString();
                case BigDecimal d -> d.toPlainString();
                case Integer i -> i.toString();
                case Long l -> l.toString();
                case Short s -> s.toString();
                case BigInteger i -> i.toString();
                case Double d when Double.isFinite(d) -> BigDecimal.valueOf(d).toPlainString();
                case Float d when Float.isFinite(d) -> BigDecimal.valueOf(d).toPlainString();
                default -> throw bad("Filter values on '" + field + "' must be text, numbers or true/false");
            };
            if (text.length() > MAX_VALUE_LENGTH) {
                throw bad("A filter value on '" + field + "' is too long");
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

        // ---- sorting ------------------------------------------------------------------------------------------

        private List<String> orderBy(QueryDefinition q) {
            List<String> order = new ArrayList<>();
            for (Sort s : q.sort()) {
                if (s == null || s.field() == null) {
                    throw bad("Every sort needs a field");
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
                    throw bad("Sort field '" + DatasetResolver.shorten(s.field())
                            + "' is not a dimension or measure of the query");
                }
                boolean desc = s.direction() == QueryDefinition.Direction.DESC;
                order.add(orderItem(index, desc));
            }
            if (order.isEmpty()) {
                for (int i = 0; i < q.dimensions().size(); i++) {
                    order.add(orderItem(i, false));
                }
            }
            return order;
        }

        /** One sort key over result column {@code c<index>}, empty values last in both directions. */
        private String orderItem(int index, boolean desc) {
            String column = dialect.quote("c" + index);
            String direction = desc ? " desc" : " asc";
            return dialect.supportsNullsLast() ? column + direction + " nulls last"
                    : "case when " + column + " is null then 1 else 0 end, " + column + direction;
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
                throw new ApiException(HttpStatus.CONFLICT, "The dataset uses " + t.qualifiedName()
                        + ", which no longer exists in the source. Update the dataset.");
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
                throw new ApiException(HttpStatus.FORBIDDEN, "The join of '" + join.alias() + "' uses "
                        + dataset.table(alias).orElseThrow().qualifiedName() + "." + column + ", which is "
                        + (hidden ? "hidden" : "masked") + " for you, so fields of '" + join.alias()
                        + "' cannot be used");
            }
        }

        private String from(DatasetTable table) {
            StringBuilder sql = new StringBuilder(tableRef(table));
            for (DatasetTable child : dataset.children(table.alias())) {
                if (!needed.contains(child.alias())) {
                    continue;
                }
                boolean nested = dataset.children(child.alias()).stream().anyMatch(c -> needed.contains(c.alias()));
                String inner = from(child);
                sql.append(child.joinType() == JoinType.INNER ? " join " : " left join ")
                        .append(nested ? "(" + inner + ")" : inner)
                        .append(" on ").append(joinCondition(child));
            }
            return sql.toString();
        }

        private String tableRef(DatasetTable table) {
            return dialect.table(table.schema(), table.table()) + " as " + dialect.quote(sqlAliases.get(table.alias()));
        }

        /** Key equality plus the joined table's own row security and that of restricted tables it needs. */
        private String joinCondition(DatasetTable child) {
            List<String> parts = new ArrayList<>();
            String parent = sqlAliases.get(child.parentAlias());
            String self = sqlAliases.get(child.alias());
            for (JoinColumn c : child.joinColumns()) {
                parts.add(dialect.column(parent, c.parentColumn()) + " = " + dialect.column(self, c.childColumn()));
            }
            addSecurity(parts, child);
            return String.join(" and ", parts);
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
                if (!needed.contains(child.alias()) && child.joinType() == JoinType.INNER && restricts(child)) {
                    conditions.add(semiJoin(child));
                }
            }
        }

        /** Whether an inner-joined table, or an inner-joined table below it, carries a row restriction. */
        private boolean restricts(DatasetTable table) {
            if (!table.active() || !plans.containsKey(table.alias())) {
                throw new ApiException(HttpStatus.CONFLICT, "The dataset joins " + table.qualifiedName()
                        + ", which no longer exists in the source. Update the dataset.");
            }
            TableAccessPlan plan = plans.get(table.alias());
            if (plan.noRows() || !plan.rowFilters().isEmpty()) {
                return true;
            }
            return dataset.children(table.alias()).stream()
                    .anyMatch(c -> c.joinType() == JoinType.INNER && restricts(c));
        }

        private String semiJoin(DatasetTable child) {
            List<String> inner = new ArrayList<>();
            String parent = sqlAliases.get(child.parentAlias());
            String self = sqlAliases.get(child.alias());
            for (JoinColumn c : child.joinColumns()) {
                inner.add(dialect.column(parent, c.parentColumn()) + " = " + dialect.column(self, c.childColumn()));
            }
            addSecurity(inner, child);
            return "exists (select 1 from " + tableRef(child) + " where " + String.join(" and ", inner) + ")";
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
                if (child.joinType() == JoinType.INNER && (needed.contains(child.alias()) || restricts(child))) {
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
                if (t.joinType() != JoinType.INNER) {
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
         * rows once per matching row on the "many" side. MIN, MAX and COUNT_DISTINCT are not affected.
         */
        private void fanOutWarnings() {
            for (int i = 0; i < measureTables.size(); i++) {
                String measureTable = measureTables.get(i);
                if (measureTable == null) {
                    continue;
                }
                ResultColumn column = columns.get(columns.size() - measureTables.size() + i);
                for (String alias : needed) {
                    DatasetTable join = dataset.table(alias).orElseThrow();
                    if (join.base() || join.cardinality() == Cardinality.ONE_TO_ONE) {
                        continue;
                    }
                    boolean below = subtree(join.alias()).contains(measureTable);
                    String many = null;
                    if (join.cardinality() == Cardinality.MANY_TO_ONE && below) {
                        many = join.parentAlias();
                    } else if (join.cardinality() == Cardinality.ONE_TO_MANY && !below) {
                        many = join.alias();
                    }
                    if (many != null) {
                        warnings.add("'" + column.label() + "' may be overstated: each row of '" + measureTable
                                + "' is repeated for every matching row of '" + many + "'. Use COUNT_DISTINCT, MIN "
                                + "or MAX, or drop the fields of '" + many + "' from this query.");
                        break;
                    }
                }
            }
        }

        private Set<String> subtree(String alias) {
            Set<String> result = new HashSet<>(Set.of(alias));
            for (DatasetTable child : dataset.children(alias)) {
                result.addAll(subtree(child.alias()));
            }
            return result;
        }
    }

    static String escapeLike(String value) {
        return PostgresDialect.INSTANCE.escapeLike(value);
    }

    private static String capitalize(String text) {
        return text.isEmpty() ? text : Character.toUpperCase(text.charAt(0)) + text.substring(1);
    }

    private static ApiException bad(String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, message);
    }
}
