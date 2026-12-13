package com.easybi.query.formula;

import com.easybi.common.ApiErrorsException;
import com.easybi.connector.dialect.SqlDialect;
import com.easybi.connector.dialect.SqlDialect.DatePart;
import com.easybi.dataset.DatasetModel.DataKind;
import com.easybi.query.QueryDefinition.TimeGrain;
import com.easybi.query.formula.Expr.Binary;
import com.easybi.query.formula.Expr.Call;
import com.easybi.query.formula.Expr.Case;
import com.easybi.query.formula.Expr.FieldRef;
import com.easybi.query.formula.Expr.In;
import com.easybi.query.formula.Expr.IsNull;
import com.easybi.query.formula.Expr.Literal;
import com.easybi.query.formula.Expr.Unary;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import org.springframework.http.HttpStatus;

/**
 * Type-checks a formula against the fields a caller may use and compiles it into SQL for one engine. Every
 * literal becomes a bound parameter (or a constant the compiler wrote itself, such as {@code ROUND} digits);
 * identifiers come only from the {@link Scope}. Fields whose formulas reference other calculated fields are
 * expanded in place, with cycles and depth checked.
 *
 * <p>Rules: a formula is either row-level (no aggregates) or aggregate (every field inside an aggregate). Aggregates
 * cannot be nested. Masked fields can only be the direct argument of COUNT or COUNT_DISTINCT; hidden fields cannot
 * be used at all. Division by zero gives NULL on every engine.
 */
public final class FormulaCompiler {

    public static final int MAX_REFERENCE_DEPTH = 10;
    /** Nodes compiled for one formula, counting every expansion of a referenced calculated field. */
    static final int MAX_EXPANDED_NODES = 5_000;
    /** Characters of SQL one formula may produce once expanded. */
    static final int MAX_SQL_LENGTH = 100_000;
    /** Nesting of one formula once expanded (one formula alone stays far below it), so the stack cannot overflow. */
    static final int MAX_EXPANDED_DEPTH = 600;
    static final int MAX_IN_VALUES = 1000;

    /** Every function of the formula language with its number of arguments (min, max). */
    public static final Map<String, int[]> FUNCTIONS = functions();

    public enum Shape { CONSTANT, ROW, AGGREGATE }

    /** What a field name resolves to for the caller. */
    public sealed interface Ref {
        /** A column field; {@code sql} is the qualified raw column. Masked columns can only be counted. */
        record Column(String name, String sql, DataKind kind, boolean masked, String table) implements Ref {
        }

        /** A calculated field, expanded in place. */
        record Calculated(String name, String expression) implements Ref {
        }

        /** A field the caller cannot use (hidden), or one whose column is gone. */
        record Denied(HttpStatus status, String code, String message) implements Ref {
        }
    }

    public interface Scope {
        /** The field with this name (or, failing that, this label), or null when there is none. */
        Ref resolve(String name);

        /** Binds a value as a parameter and returns its placeholder, e.g. {@code :p3}. */
        String bind(Object value);
    }

    /**
     * A compiled formula. {@code tables} are the dataset tables it reads; {@code additiveTables} those read inside
     * SUM, AVG or COUNT (for fan-out warnings); {@code countsRows} whether it has {@code COUNT()};
     * {@code references} the fields it names directly; {@code aggregates} every aggregate call in it (its SQL
     * appears verbatim in {@code sql}), so a query can compute them apart and combine them with the rest of the
     * formula.
     */
    public record Result(String sql, DataKind type, Shape shape, Set<String> tables, Set<String> additiveTables,
                         boolean countsRows, List<String> references, List<Aggregate> aggregates) {
        public boolean aggregate() {
            return shape == Shape.AGGREGATE;
        }
    }

    /**
     * One aggregate call of a formula: its SQL, type and the tables it reads; {@code additive} for SUM, AVG and
     * COUNT; {@code counting} for COUNT and COUNT_DISTINCT; {@code countsRows} for {@code COUNT()}.
     */
    public record Aggregate(String sql, DataKind type, Set<String> tables, boolean additive, boolean counting,
                            boolean countsRows) {
    }

    private record Frag(String sql, DataKind type, Shape shape, boolean condition, Set<String> tables,
                        Set<String> additive, boolean countsRows) {
    }

    private final Scope scope;
    private final SqlDialect d;
    private final LocalDate today;
    private final Deque<String> expanding = new ArrayDeque<>();
    private final Set<String> references = new LinkedHashSet<>();
    private final List<Aggregate> aggregates = new ArrayList<>();
    private int nodes;
    private int depth;

    private FormulaCompiler(Scope scope, SqlDialect dialect, LocalDate today) {
        this.scope = scope;
        this.d = dialect;
        this.today = today;
    }

    /** Parses, checks and compiles a formula; errors carry a code and the position in the formula. */
    public static Result compile(String formula, Scope scope, SqlDialect dialect, LocalDate today) {
        Expr expr = FormulaParser.parse(formula);
        FormulaCompiler compiler = new FormulaCompiler(scope, dialect, today);
        Frag f = compiler.compile(expr, false);
        if (f.shape() == Shape.CONSTANT) {
            throw FormulaErrors.at("CONSTANT_FORMULA", expr, "A formula must use at least one field or an "
                    + "aggregate such as COUNT()");
        }
        return new Result(compiler.value(f), f.type() == null ? DataKind.TEXT : f.type(), f.shape(), f.tables(),
                f.additive(), f.countsRows(), List.copyOf(compiler.references), List.copyOf(compiler.aggregates));
    }

    // ---- nodes --------------------------------------------------------------------------------------------------

    /**
     * Compiles one node. Referenced calculated fields are expanded in place, so a formula's size can multiply with
     * every level of references: the node count and the SQL length are bounded across the whole expansion.
     */
    private Frag compile(Expr e, boolean countable) {
        if (++nodes > MAX_EXPANDED_NODES || depth >= MAX_EXPANDED_DEPTH) {
            throw tooLarge(e);
        }
        depth++;
        Frag f;
        try {
            f = node(e, countable);
        } finally {
            depth--;
        }
        if (f.sql().length() > MAX_SQL_LENGTH) {
            throw tooLarge(e);
        }
        return f;
    }

    private static ApiErrorsException tooLarge(Expr e) {
        return FormulaErrors.at("FORMULA_TOO_COMPLEX", e, "The formula is too large once the calculated fields it "
                + "refers to are expanded; simplify it or refer to fewer fields");
    }

    private Frag node(Expr e, boolean countable) {
        return switch (e) {
            case Literal l -> literal(l);
            case FieldRef r -> field(r, countable);
            case Unary u -> unary(u);
            case Binary b -> binary(b);
            case Call c -> call(c);
            case Case c -> caseWhen(c);
            case IsNull n -> {
                Frag x = compile(n.operand(), false);
                yield frag("(" + value(x) + (n.negated() ? " is not null)" : " is null)"), DataKind.BOOLEAN, true,
                        n, x);
            }
            case In in -> in(in);
        };
    }

    private Frag literal(Literal l) {
        return switch (l.value()) {
            case null -> frag("null", null, false, l);
            case Boolean b -> frag(d.booleanLiteral(b), DataKind.BOOLEAN, false, l);
            case BigDecimal n -> frag(scope.bind(number(n)), DataKind.NUMBER, false, l);
            case String s -> frag(d.textParameter(scope.bind(s)), DataKind.TEXT, false, l);
            default -> throw new IllegalStateException();
        };
    }

    /** Whole numbers that fit an int are bound as integers, so engines accept them where an integer is needed. */
    private static Object number(BigDecimal n) {
        BigDecimal stripped = n.stripTrailingZeros();
        if (stripped.scale() <= 0 && stripped.precision() - stripped.scale() <= 9) {
            return stripped.intValueExact();
        }
        return n;
    }

    private Frag field(FieldRef r, boolean countable) {
        Ref ref = scope.resolve(r.name());
        if (ref == null) {
            throw FormulaErrors.at("UNKNOWN_FIELD", r, "There is no field '" + shorten(r.name()) + "'");
        }
        if (expanding.isEmpty()) {
            references.add(switch (ref) {
                case Ref.Column c -> c.name();
                case Ref.Calculated c -> c.name();
                case Ref.Denied ignored -> r.name();
            });
        }
        return switch (ref) {
            case Ref.Denied denied -> throw FormulaErrors.at(denied.status(), denied.code(), r.pos(), r.length(),
                    denied.message());
            case Ref.Column c -> {
                if (c.masked() && !countable) {
                    throw FormulaErrors.at(HttpStatus.FORBIDDEN, "FIELD_MASKED", r.pos(), r.length(), "Field '"
                            + c.name() + "' is masked for you; in a formula it can only be counted (COUNT or "
                            + "COUNT_DISTINCT)");
                }
                yield new Frag(c.sql(), c.kind(), Shape.ROW, false, Set.of(c.table()), Set.of(), false);
            }
            case Ref.Calculated c -> expand(r, c);
        };
    }

    private Frag expand(FieldRef r, Ref.Calculated c) {
        if (expanding.contains(c.name())) {
            List<String> chain = new ArrayList<>(expanding.reversed());
            chain.add(c.name());
            throw FormulaErrors.at("CIRCULAR_REFERENCE", r, "The formula refers back to itself: "
                    + String.join(" -> ", chain));
        }
        if (expanding.size() >= MAX_REFERENCE_DEPTH) {
            throw FormulaErrors.at("FORMULA_TOO_COMPLEX", r, "Calculated fields can refer to each other at most "
                    + MAX_REFERENCE_DEPTH + " levels deep");
        }
        expanding.push(c.name());
        try {
            return compile(FormulaParser.parse(c.expression()), false);
        } catch (ApiErrorsException e) {
            throw e.withField(c.name());
        } finally {
            expanding.pop();
        }
    }

    private Frag unary(Unary u) {
        Frag x = compile(u.operand(), false);
        if (u.op().equals("NOT")) {
            expect(x, u.operand(), DataKind.BOOLEAN, "NOT");
            return frag("(not " + condition(x) + ")", DataKind.BOOLEAN, true, u, x);
        }
        expect(x, u.operand(), DataKind.NUMBER, "'-'");
        return frag("(- " + value(x) + ")", DataKind.NUMBER, false, u, x);
    }

    private Frag binary(Binary b) {
        switch (b.op()) {
            case "AND", "OR" -> {
                Frag l = compile(b.left(), false);
                Frag r = compile(b.right(), false);
                expect(l, b.left(), DataKind.BOOLEAN, b.op());
                expect(r, b.right(), DataKind.BOOLEAN, b.op());
                return frag("(" + condition(l) + " " + b.op().toLowerCase(Locale.ROOT) + " " + condition(r) + ")",
                        DataKind.BOOLEAN, true, b, l, r);
            }
            case "+", "-", "*", "/" -> {
                Frag l = compile(b.left(), false);
                Frag r = compile(b.right(), false);
                for (Frag f : List.of(l, r)) {
                    if (f.type() != null && f.type() != DataKind.NUMBER) {
                        throw FormulaErrors.at("TYPE_MISMATCH", f == l ? b.left() : b.right(), "'" + b.op()
                                + "' needs numbers, not " + kind(f.type())
                                + (b.op().equals("+") && f.type() == DataKind.TEXT ? "; use CONCAT to join text" : ""));
                    }
                }
                String sql = b.op().equals("/") ? d.divide(value(l), value(r))
                        : "(" + value(l) + " " + b.op() + " " + value(r) + ")";
                return frag(sql, DataKind.NUMBER, false, b, l, r);
            }
            default -> {
                Frag[] pair = comparablePair(b.left(), b.right(), b);
                boolean ordered = !b.op().equals("=") && !b.op().equals("<>");
                if (ordered && pair[0].type() == DataKind.BOOLEAN) {
                    throw FormulaErrors.at("TYPE_MISMATCH", b, "True/false values can only be compared with = or <>");
                }
                return frag("(" + value(pair[0]) + " " + b.op() + " " + value(pair[1]) + ")", DataKind.BOOLEAN, true,
                        b, pair);
            }
        }
    }

    private Frag in(In in) {
        if (in.values().size() > MAX_IN_VALUES) {
            throw FormulaErrors.at("FORMULA_TOO_COMPLEX", in, "IN can list at most " + MAX_IN_VALUES + " values");
        }
        Frag x = compile(in.operand(), false);
        List<Frag> parts = new ArrayList<>(List.of(x));
        List<String> values = new ArrayList<>();
        for (Expr v : in.values()) {
            Frag f = hinted(v, x.type());
            comparable(x, f, v);
            parts.add(f);
            values.add(value(f));
        }
        return frag("(" + value(x) + (in.negated() ? " not in (" : " in (") + String.join(", ", values) + "))",
                DataKind.BOOLEAN, true, in, parts.toArray(Frag[]::new));
    }

    private Frag caseWhen(Case c) {
        List<Frag> parts = new ArrayList<>();
        StringBuilder sql = new StringBuilder("case");
        Frag subject = null;
        if (c.subject() != null) {
            subject = compile(c.subject(), false);
            parts.add(subject);
            sql.append(' ').append(value(subject));
        }
        List<Frag> results = new ArrayList<>();
        for (int i = 0; i < c.whens().size(); i++) {
            Expr when = c.whens().get(i);
            Frag w;
            if (subject == null) {
                w = compile(when, false);
                expect(w, when, DataKind.BOOLEAN, "WHEN");
            } else {
                w = hinted(when, subject.type());
                comparable(subject, w, when);
            }
            Frag then = compile(c.thens().get(i), false);
            parts.add(w);
            parts.add(then);
            results.add(then);
            sql.append(" when ").append(subject == null ? condition(w) : value(w)).append(" then ").append(value(then));
        }
        if (c.otherwise() != null) {
            Frag otherwise = compile(c.otherwise(), false);
            parts.add(otherwise);
            results.add(otherwise);
            sql.append(" else ").append(value(otherwise));
        }
        sql.append(" end");
        return frag(sql.toString(), common(results, c), false, c, parts.toArray(Frag[]::new));
    }

    // ---- functions ----------------------------------------------------------------------------------------------

    private Frag call(Call c) {
        int[] arity = FUNCTIONS.get(c.name());
        if (arity == null) {
            throw FormulaErrors.at("UNKNOWN_FUNCTION", c.pos(), c.name().length(), "Unknown function " + c.name()
                    + ". Available: " + String.join(", ", FUNCTIONS.keySet()));
        }
        int n = c.args().size();
        if (n < arity[0] || n > arity[1]) {
            String expected = arity[0] == arity[1] ? String.valueOf(arity[0])
                    : arity[1] == Integer.MAX_VALUE ? "at least " + arity[0] : arity[0] + " to " + arity[1];
            throw FormulaErrors.at("WRONG_ARGUMENT_COUNT", c, c.name() + " takes " + expected + " argument"
                    + (expected.equals("1") ? "" : "s") + ", not " + n);
        }
        List<Expr> a = c.args();
        return switch (c.name()) {
            case "SUM", "AVG", "MIN", "MAX", "COUNT", "COUNT_DISTINCT" -> aggregate(c);
            case "IF" -> {
                Frag test = compile(a.get(0), false);
                expect(test, a.get(0), DataKind.BOOLEAN, "IF");
                Frag then = compile(a.get(1), false);
                Frag otherwise = n == 3 ? compile(a.get(2), false) : null;
                List<Frag> results = otherwise == null ? List.of(then) : List.of(then, otherwise);
                String sql = "case when " + condition(test) + " then " + value(then)
                        + (otherwise == null ? "" : " else " + value(otherwise)) + " end";
                yield frag(sql, common(results, c), false, c,
                        otherwise == null ? new Frag[]{test, then} : new Frag[]{test, then, otherwise});
            }
            case "COALESCE" -> {
                List<Frag> parts = args(a);
                yield frag("coalesce(" + values(parts) + ")", common(parts, c), false, c, parts.toArray(Frag[]::new));
            }
            case "NULLIF" -> {
                Frag[] pair = comparablePair(a.get(0), a.get(1), c);
                yield frag("nullif(" + value(pair[0]) + ", " + value(pair[1]) + ")",
                        pair[0].type() != null ? pair[0].type() : pair[1].type(), false, c, pair);
            }
            case "CONCAT" -> {
                List<Frag> parts = args(a);
                yield frag(d.concat(parts.stream().map(this::value).toList()), DataKind.TEXT, false, c,
                        parts.toArray(Frag[]::new));
            }
            case "UPPER", "LOWER", "TRIM", "LENGTH" -> {
                Frag x = typed(a.getFirst(), DataKind.TEXT, c.name());
                String sql = switch (c.name()) {
                    case "UPPER" -> "upper(" + value(x) + ")";
                    case "LOWER" -> "lower(" + value(x) + ")";
                    case "TRIM" -> d.trim(value(x));
                    default -> d.length(value(x));
                };
                yield frag(sql, c.name().equals("LENGTH") ? DataKind.NUMBER : DataKind.TEXT, false, c, x);
            }
            case "LEFT", "RIGHT" -> {
                Frag x = typed(a.get(0), DataKind.TEXT, c.name());
                Frag count = typed(a.get(1), DataKind.NUMBER, c.name());
                String chars = d.castToInteger(value(count));
                yield frag(c.name().equals("LEFT") ? d.left(value(x), chars) : d.right(value(x), chars), DataKind.TEXT,
                        false, c, x, count);
            }
            case "YEAR", "QUARTER", "MONTH", "DAY" -> {
                Frag x = temporal(a.getFirst(), c.name());
                yield frag(d.datePart(DatePart.valueOf(c.name()), value(x)), DataKind.NUMBER, false, c, x);
            }
            case "DATE_TRUNC" -> {
                TimeGrain grain = unit(a.get(0), c.name());
                Frag x = temporal(a.get(1), c.name());
                yield frag(d.timeGrain(grain, value(x)), DataKind.DATE, false, c, x);
            }
            case "DATEDIFF" -> {
                TimeGrain grain = unit(a.get(0), c.name());
                Frag start = temporal(a.get(1), c.name());
                Frag end = temporal(a.get(2), c.name());
                yield frag(d.dateDiff(grain, value(start), value(end)), DataKind.NUMBER, false, c, start, end);
            }
            case "TODAY" -> frag(d.dateParameter(scope.bind(d.bindDate(today))), DataKind.DATE, false, c);
            case "ROUND" -> {
                Frag x = typed(a.get(0), DataKind.NUMBER, c.name());
                yield frag(d.round(value(x), n == 2 ? digits(a.get(1)) : 0), DataKind.NUMBER, false, c, x);
            }
            case "ABS", "FLOOR", "CEIL" -> {
                Frag x = typed(a.getFirst(), DataKind.NUMBER, c.name());
                String sql = c.name().equals("CEIL") ? d.ceil(value(x))
                        : c.name().toLowerCase(Locale.ROOT) + "(" + value(x) + ")";
                yield frag(sql, DataKind.NUMBER, false, c, x);
            }
            default -> throw new IllegalStateException(c.name());
        };
    }

    private Frag aggregate(Call c) {
        String name = c.name();
        if (c.args().isEmpty()) {
            aggregates.add(new Aggregate("count(*)", DataKind.NUMBER, Set.of(), true, true, true));
            return new Frag("count(*)", DataKind.NUMBER, Shape.AGGREGATE, false, Set.of(), Set.of(), true);
        }
        Expr arg = c.args().getFirst();
        boolean counting = name.equals("COUNT") || name.equals("COUNT_DISTINCT");
        Frag x = compile(arg, counting && arg instanceof FieldRef);
        if (x.shape() == Shape.AGGREGATE) {
            throw FormulaErrors.at("NESTED_AGGREGATE", arg, "An aggregate cannot contain another aggregate");
        }
        if ((name.equals("SUM") || name.equals("AVG")) && x.type() != null && x.type() != DataKind.NUMBER) {
            throw FormulaErrors.at("TYPE_MISMATCH", arg, name + " needs a number, not " + kind(x.type()));
        }
        if ((name.equals("MIN") || name.equals("MAX")) && x.type() == DataKind.BOOLEAN) {
            throw FormulaErrors.at("TYPE_MISMATCH", arg, name + " cannot be applied to true/false values");
        }
        String v = value(x);
        String sql = switch (name) {
            case "SUM" -> "sum(" + v + ")";
            case "AVG" -> d.avg(v);
            case "MIN" -> "min(" + v + ")";
            case "MAX" -> "max(" + v + ")";
            case "COUNT" -> "count(" + v + ")";
            default -> "count(distinct " + v + ")";
        };
        DataKind type = name.equals("MIN") || name.equals("MAX") ? x.type() : DataKind.NUMBER;
        boolean additive = name.equals("SUM") || name.equals("AVG") || name.equals("COUNT");
        aggregates.add(new Aggregate(sql, type, Set.copyOf(x.tables()), additive, counting, false));
        return new Frag(sql, type, Shape.AGGREGATE, false, x.tables(), additive ? x.tables() : Set.of(), false);
    }

    private List<Frag> args(List<Expr> args) {
        return args.stream().map(a -> compile(a, false)).toList();
    }

    private Frag typed(Expr e, DataKind kind, String function) {
        Frag f = compile(e, false);
        expect(f, e, kind, function);
        return f;
    }

    private Frag temporal(Expr e, String function) {
        Frag f = hinted(e, DataKind.DATE);
        if (f.type() != null && !f.type().temporal()) {
            throw FormulaErrors.at("TYPE_MISMATCH", e, function + " needs a date or timestamp, not " + kind(f.type()));
        }
        return f;
    }

    private static TimeGrain unit(Expr e, String function) {
        if (e instanceof Literal l && l.value() instanceof String s) {
            try {
                return TimeGrain.valueOf(s.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ignored) {
                // reported below
            }
        }
        throw FormulaErrors.at("INVALID_ARGUMENT", e, function + " needs the unit as text: 'day', 'week', 'month', "
                + "'quarter' or 'year'");
    }

    private static int digits(Expr e) {
        if (e instanceof Literal l && l.value() instanceof BigDecimal n) {
            BigDecimal stripped = n.stripTrailingZeros();
            if (stripped.scale() <= 0 && n.compareTo(BigDecimal.TEN) <= 0) {
                return n.intValue();
            }
        }
        throw FormulaErrors.at("INVALID_ARGUMENT", e, "ROUND needs the number of decimal places as a whole number "
                + "from 0 to 10");
    }

    // ---- types --------------------------------------------------------------------------------------------------

    /** Compiles {@code e}; text literals become dates or timestamps where a date is expected. */
    private Frag hinted(Expr e, DataKind hint) {
        if (hint != null && hint.temporal() && e instanceof Literal l && l.value() instanceof String s) {
            try {
                return frag(d.dateParameter(scope.bind(d.bindDate(LocalDate.parse(s.trim())))), DataKind.DATE, false,
                        l);
            } catch (DateTimeParseException notADate) {
                try {
                    LocalDateTime ts = LocalDateTime.parse(s.trim().replace(' ', 'T'));
                    return frag(d.timestampParameter(scope.bind(d.bindTimestamp(ts))), DataKind.TIMESTAMP, false, l);
                } catch (DateTimeParseException notATimestamp) {
                    throw FormulaErrors.at("TYPE_MISMATCH", l, "'" + shorten(s) + "' is not a date; write dates as "
                            + "'YYYY-MM-DD' (or 'YYYY-MM-DD HH:MM:SS')");
                }
            }
        }
        return compile(e, false);
    }

    /** Both sides of a comparison, with a text literal read as a date when the other side is a date. */
    private Frag[] comparablePair(Expr left, Expr right, Expr at) {
        Frag l;
        Frag r;
        if (left instanceof Literal ll && ll.value() instanceof String && !(right instanceof Literal)) {
            r = compile(right, false);
            l = hinted(left, r.type());
        } else {
            l = compile(left, false);
            r = hinted(right, l.type());
        }
        comparable(l, r, at);
        return new Frag[]{l, r};
    }

    private static void comparable(Frag a, Frag b, Expr at) {
        if (a.type() == null || b.type() == null) {
            throw FormulaErrors.at("USE_IS_NULL", at, "Nothing equals NULL; use IS NULL or IS NOT NULL");
        }
        if (a.type() != b.type() && !(a.type().temporal() && b.type().temporal())) {
            throw FormulaErrors.at("TYPE_MISMATCH", at, "Cannot compare " + kind(a.type()) + " with " + kind(b.type()));
        }
    }

    private static void expect(Frag f, Expr e, DataKind kind, String what) {
        if (f.type() != null && f.type() != kind) {
            throw FormulaErrors.at("TYPE_MISMATCH", e, what + " needs " + article(kind) + ", not " + kind(f.type()));
        }
    }

    /** The one type all results share (dates and timestamps mix as timestamps); null when all are NULL. */
    private static DataKind common(List<Frag> results, Expr at) {
        DataKind type = null;
        for (Frag f : results) {
            if (f.type() == null || f.type() == type) {
                continue;
            }
            if (type == null) {
                type = f.type();
            } else if (type.temporal() && f.type().temporal()) {
                type = DataKind.TIMESTAMP;
            } else {
                throw FormulaErrors.at("TYPE_MISMATCH", at, "The possible results have different types: "
                        + kind(type) + " and " + kind(f.type()));
            }
        }
        return type;
    }

    private static String kind(DataKind kind) {
        return kind == DataKind.BOOLEAN ? "true/false" : kind.name().toLowerCase(Locale.ROOT);
    }

    private static String article(DataKind kind) {
        return switch (kind) {
            case NUMBER -> "a number";
            case TEXT -> "text";
            case BOOLEAN -> "a condition (true/false)";
            case DATE, TIMESTAMP -> "a date";
        };
    }

    // ---- SQL fragments ------------------------------------------------------------------------------------------

    private String value(Frag f) {
        return f.condition() ? d.booleanValue(f.sql()) : f.sql();
    }

    private String values(List<Frag> parts) {
        return String.join(", ", parts.stream().map(this::value).toList());
    }

    private String condition(Frag f) {
        return f.condition() ? f.sql() : d.booleanCondition(f.sql());
    }

    /** A node built from parts: its shape, tables and flags combine theirs; row values and aggregates cannot mix. */
    private static Frag frag(String sql, DataKind type, boolean condition, Expr at, Frag... parts) {
        Shape shape = Shape.CONSTANT;
        Set<String> tables = new LinkedHashSet<>();
        Set<String> additive = new LinkedHashSet<>();
        boolean countsRows = false;
        for (Frag p : parts) {
            if (p.shape() != Shape.CONSTANT) {
                if (shape != Shape.CONSTANT && shape != p.shape()) {
                    throw FormulaErrors.at("MIXED_AGGREGATION", at, "This mixes row values with aggregates: put every "
                            + "field inside SUM, AVG, MIN, MAX, COUNT or COUNT_DISTINCT, or none of them");
                }
                shape = p.shape();
            }
            tables.addAll(p.tables());
            additive.addAll(p.additive());
            countsRows |= p.countsRows();
        }
        return new Frag(sql, type, shape, condition, tables, additive, countsRows);
    }

    private static String shorten(String text) {
        return text.length() > 80 ? text.substring(0, 80) + "…" : text;
    }

    private static Map<String, int[]> functions() {
        Map<String, int[]> f = new TreeMap<>();
        int many = Integer.MAX_VALUE;
        f.put("IF", new int[]{2, 3});
        f.put("COALESCE", new int[]{2, many});
        f.put("NULLIF", new int[]{2, 2});
        f.put("CONCAT", new int[]{2, many});
        for (String one : List.of("UPPER", "LOWER", "TRIM", "LENGTH", "YEAR", "QUARTER", "MONTH", "DAY", "ABS",
                "FLOOR", "CEIL", "SUM", "AVG", "MIN", "MAX", "COUNT_DISTINCT")) {
            f.put(one, new int[]{1, 1});
        }
        f.put("LEFT", new int[]{2, 2});
        f.put("RIGHT", new int[]{2, 2});
        f.put("DATE_TRUNC", new int[]{2, 2});
        f.put("DATEDIFF", new int[]{3, 3});
        f.put("TODAY", new int[]{0, 0});
        f.put("ROUND", new int[]{1, 2});
        f.put("COUNT", new int[]{0, 1});
        return java.util.Collections.unmodifiableMap(f);
    }
}
