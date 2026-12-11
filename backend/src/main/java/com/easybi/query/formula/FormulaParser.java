package com.easybi.query.formula;

import com.easybi.query.formula.Expr.Binary;
import com.easybi.query.formula.Expr.Call;
import com.easybi.query.formula.Expr.Case;
import com.easybi.query.formula.Expr.FieldRef;
import com.easybi.query.formula.Expr.In;
import com.easybi.query.formula.Expr.IsNull;
import com.easybi.query.formula.Expr.Literal;
import com.easybi.query.formula.Expr.Unary;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * A hand-written recursive-descent parser for EasyBi's formula language. It accepts only the grammar below and
 * never passes text through to SQL: the result is a syntax tree that {@link FormulaCompiler} checks and compiles.
 *
 * <pre>
 * formula    = or
 * or         = and { OR and }
 * and        = not { AND not }
 * not        = NOT not | comparison
 * comparison = additive [ ( = | &lt;&gt; | != | &lt; | &lt;= | &gt; | &gt;= ) additive
 *                       | IS [NOT] NULL | [NOT] IN ( formula { , formula } ) ]
 * additive   = term { ( + | - ) term }
 * term       = unary { ( * | / ) unary }
 * unary      = - unary | primary
 * primary    = number | 'text' | TRUE | FALSE | NULL | [field name] | function ( [ formula { , formula } ] )
 *            | ( formula ) | CASE [ formula ] WHEN formula THEN formula { WHEN .. THEN .. } [ ELSE formula ] END
 * </pre>
 * Keywords and function names are case-insensitive. Text uses single quotes; write {@code ''} for a quote.
 */
public final class FormulaParser {

    public static final int MAX_LENGTH = 4000;
    static final int MAX_DEPTH = 40;
    static final int MAX_NODES = 500;

    private static final Set<String> KEYWORDS = Set.of("AND", "OR", "NOT", "IS", "NULL", "IN", "TRUE", "FALSE",
            "CASE", "WHEN", "THEN", "ELSE", "END");
    private static final Set<String> COMPARISONS = Set.of("=", "<>", "!=", "<", "<=", ">", ">=");

    private enum Kind { NUMBER, TEXT, FIELD, WORD, SYMBOL, END }

    private record Token(Kind kind, String text, int pos, int length) {
        boolean is(String symbolOrKeyword) {
            return (kind == Kind.SYMBOL || kind == Kind.WORD) && text.equals(symbolOrKeyword);
        }

        boolean comparison() {
            return kind == Kind.SYMBOL && COMPARISONS.contains(text);
        }
    }

    private final String source;
    private final List<Token> tokens;
    private int index;
    private int depth;
    private int nodes;

    private FormulaParser(String source) {
        this.source = source;
        this.tokens = tokenize(source);
    }

    /** Parses a formula, or throws an error with code, position and length. */
    public static Expr parse(String formula) {
        if (formula == null || formula.isBlank()) {
            throw FormulaErrors.at("EMPTY_FORMULA", 0, 1, "The formula is empty");
        }
        if (formula.length() > MAX_LENGTH) {
            throw FormulaErrors.at("FORMULA_TOO_LONG", MAX_LENGTH, 1, "A formula can be at most " + MAX_LENGTH
                    + " characters long");
        }
        FormulaParser parser = new FormulaParser(formula);
        Expr expr = parser.or();
        Token rest = parser.peek();
        if (rest.kind() != Kind.END) {
            throw parser.unexpected(rest, "an operator or the end of the formula");
        }
        return expr;
    }

    // ---- grammar ------------------------------------------------------------------------------------------------

    private Expr or() {
        enter(peek());
        Expr left = and();
        while (accept("OR")) {
            left = binary("OR", left, and());
        }
        depth--;
        return left;
    }

    private Expr and() {
        Expr left = not();
        while (accept("AND")) {
            left = binary("AND", left, not());
        }
        return left;
    }

    private Expr not() {
        if (peek().is("NOT")) {
            Token op = next();
            enter(op);
            Expr operand = not();
            depth--;
            return node(new Unary("NOT", operand, op.pos(), end(operand) - op.pos()));
        }
        return comparison();
    }

    private Expr comparison() {
        Expr left = additive();
        Token t = peek();
        if (t.comparison()) {
            next();
            Expr result = binary(t.text().equals("!=") ? "<>" : t.text(), left, additive());
            Token again = peek();
            if (again.comparison()) {
                throw FormulaErrors.at("SYNTAX_ERROR", again.pos(), again.length(), "Comparisons cannot be chained; "
                        + "join them with AND");
            }
            return result;
        }
        if (t.is("IS")) {
            next();
            boolean negated = accept("NOT");
            Token n = expect("NULL", "NULL after IS");
            return node(new IsNull(left, negated, left.pos(), n.pos() + n.length() - left.pos()));
        }
        boolean negated = false;
        if (t.is("NOT") && tokens.get(index + 1).is("IN")) {
            next();
            negated = true;
            t = peek();
        }
        if (t.is("IN")) {
            next();
            expect("(", "'(' after IN");
            List<Expr> values = new ArrayList<>();
            do {
                values.add(or());
            } while (accept(","));
            Token close = expect(")", "')' to close the IN list");
            return node(new In(left, values, negated, left.pos(), close.pos() + 1 - left.pos()));
        }
        return left;
    }

    private Expr additive() {
        Expr left = term();
        while (peek().is("+") || peek().is("-")) {
            left = binary(next().text(), left, term());
        }
        return left;
    }

    private Expr term() {
        Expr left = unary();
        while (peek().is("*") || peek().is("/")) {
            left = binary(next().text(), left, unary());
        }
        return left;
    }

    private Expr unary() {
        if (peek().is("-")) {
            Token op = next();
            enter(op);
            Expr operand = unary();
            depth--;
            return node(new Unary("-", operand, op.pos(), end(operand) - op.pos()));
        }
        return primary();
    }

    private Expr primary() {
        Token t = next();
        return switch (t.kind()) {
            case NUMBER -> node(new Literal(new BigDecimal(t.text()), t.pos(), t.length()));
            case TEXT -> node(new Literal(t.text(), t.pos(), t.length()));
            case FIELD -> node(new FieldRef(t.text(), t.pos(), t.length()));
            case WORD -> word(t);
            case SYMBOL -> {
                if (!t.is("(")) {
                    throw unexpected(t, "a value, a [field] or a function");
                }
                Expr inner = or();
                expect(")", "')'");
                yield inner;
            }
            case END -> throw unexpected(t, "a value, a [field] or a function");
        };
    }

    private Expr word(Token t) {
        switch (t.text()) {
            case "TRUE", "FALSE" -> {
                return node(new Literal(t.text().equals("TRUE"), t.pos(), t.length()));
            }
            case "NULL" -> {
                return node(new Literal(null, t.pos(), t.length()));
            }
            case "CASE" -> {
                return caseExpression(t);
            }
            default -> {
                if (KEYWORDS.contains(t.text())) {
                    throw unexpected(t, "a value, a [field] or a function");
                }
                if (!peek().is("(")) {
                    throw FormulaErrors.at("SYNTAX_ERROR", t.pos(), t.length(), "'" + original(t) + "' is not a "
                            + "value. Write fields in square brackets, like [" + original(t) + "], and text in single "
                            + "quotes");
                }
                next();
                List<Expr> args = new ArrayList<>();
                if (!peek().is(")")) {
                    do {
                        args.add(or());
                    } while (accept(","));
                }
                Token close = expect(")", "')' to close " + t.text() + "(");
                return node(new Call(t.text(), args, t.pos(), close.pos() + 1 - t.pos()));
            }
        }
    }

    private Expr caseExpression(Token start) {
        Expr subject = peek().is("WHEN") ? null : or();
        List<Expr> whens = new ArrayList<>();
        List<Expr> thens = new ArrayList<>();
        while (accept("WHEN")) {
            whens.add(or());
            expect("THEN", "THEN");
            thens.add(or());
        }
        if (whens.isEmpty()) {
            throw unexpected(peek(), "WHEN");
        }
        Expr otherwise = accept("ELSE") ? or() : null;
        Token end = expect("END", "END to close CASE");
        return node(new Case(subject, whens, thens, otherwise, start.pos(), end.pos() + end.length() - start.pos()));
    }

    // ---- helpers ------------------------------------------------------------------------------------------------

    private Expr binary(String op, Expr left, Expr right) {
        return node(new Binary(op, left, right, left.pos(), end(right) - left.pos()));
    }

    private void enter(Token at) {
        if (++depth > MAX_DEPTH) {
            throw FormulaErrors.at("FORMULA_TOO_COMPLEX", at.pos(), at.length(), "The formula is nested too deeply "
                    + "(at most " + MAX_DEPTH + " levels)");
        }
    }

    private Expr node(Expr e) {
        if (++nodes > MAX_NODES) {
            throw FormulaErrors.at("FORMULA_TOO_COMPLEX", e.pos(), e.length(), "The formula is too long (at most "
                    + MAX_NODES + " parts)");
        }
        return e;
    }

    private static int end(Expr e) {
        return e.pos() + e.length();
    }

    private String original(Token t) {
        return source.substring(t.pos(), t.pos() + t.length());
    }

    private Token peek() {
        return tokens.get(index);
    }

    private Token next() {
        Token t = tokens.get(index);
        if (t.kind() != Kind.END) {
            index++;
        }
        return t;
    }

    private boolean accept(String symbol) {
        if (peek().is(symbol)) {
            next();
            return true;
        }
        return false;
    }

    private Token expect(String symbol, String what) {
        Token t = peek();
        if (!t.is(symbol)) {
            throw unexpected(t, what);
        }
        return next();
    }

    private RuntimeException unexpected(Token t, String expected) {
        boolean atEnd = t.kind() == Kind.END;
        String found = atEnd ? "the end of the formula" : "'" + original(t) + "'";
        return FormulaErrors.at("SYNTAX_ERROR", atEnd ? Math.max(source.length() - 1, 0) : t.pos(), t.length(),
                "Expected " + expected + " but found " + found);
    }

    // ---- tokens -------------------------------------------------------------------------------------------------

    private static List<Token> tokenize(String s) {
        List<Token> tokens = new ArrayList<>();
        int i = 0;
        while (i < s.length()) {
            char c = s.charAt(i);
            if (Character.isWhitespace(c)) {
                i++;
            } else if (Character.isDigit(c) || c == '.' && i + 1 < s.length() && Character.isDigit(s.charAt(i + 1))) {
                i = number(s, i, tokens);
            } else if (c == '\'') {
                i = text(s, i, tokens);
            } else if (c == '[') {
                int close = s.indexOf(']', i);
                if (close < 0) {
                    throw FormulaErrors.at("SYNTAX_ERROR", i, 1, "This field reference has no closing ']'");
                }
                String name = s.substring(i + 1, close).trim();
                if (name.isEmpty() || name.indexOf('[') >= 0) {
                    throw FormulaErrors.at("SYNTAX_ERROR", i, close + 1 - i, "Write a field name between the "
                            + "brackets, like [revenue]");
                }
                tokens.add(new Token(Kind.FIELD, name, i, close + 1 - i));
                i = close + 1;
            } else if (Character.isLetter(c) || c == '_') {
                int start = i;
                while (i < s.length() && (Character.isLetterOrDigit(s.charAt(i)) || s.charAt(i) == '_')) {
                    i++;
                }
                tokens.add(new Token(Kind.WORD, s.substring(start, i).toUpperCase(Locale.ROOT), start, i - start));
            } else {
                String two = i + 1 < s.length() ? s.substring(i, i + 2) : "";
                if (COMPARISONS.contains(two)) {
                    tokens.add(new Token(Kind.SYMBOL, two, i, 2));
                    i += 2;
                } else if ("+-*/(),=<>".indexOf(c) >= 0) {
                    tokens.add(new Token(Kind.SYMBOL, String.valueOf(c), i, 1));
                    i++;
                } else {
                    throw FormulaErrors.at("SYNTAX_ERROR", i, 1, "Unexpected character '" + c + "'");
                }
            }
        }
        tokens.add(new Token(Kind.END, "", s.length(), 0));
        return tokens;
    }

    private static int number(String s, int start, List<Token> tokens) {
        int i = start;
        while (i < s.length() && Character.isDigit(s.charAt(i))) {
            i++;
        }
        if (i < s.length() && s.charAt(i) == '.') {
            i++;
            while (i < s.length() && Character.isDigit(s.charAt(i))) {
                i++;
            }
        }
        if (i - start > 40) {
            throw FormulaErrors.at("SYNTAX_ERROR", start, i - start, "This number is too long");
        }
        String number = s.substring(start, i);
        tokens.add(new Token(Kind.NUMBER, number.startsWith(".") ? "0" + number : number, start, i - start));
        return i;
    }

    private static int text(String s, int start, List<Token> tokens) {
        int i = start + 1;
        StringBuilder text = new StringBuilder();
        while (true) {
            if (i >= s.length()) {
                throw FormulaErrors.at("SYNTAX_ERROR", start, 1, "This text has no closing quote (')");
            }
            char d = s.charAt(i++);
            if (d != '\'') {
                text.append(d);
            } else if (i < s.length() && s.charAt(i) == '\'') {
                text.append('\'');
                i++;
            } else {
                break;
            }
        }
        tokens.add(new Token(Kind.TEXT, text.toString(), start, i - start));
        return i;
    }
}
