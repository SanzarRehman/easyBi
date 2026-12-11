package com.easybi.query.formula;

import java.util.List;

/**
 * The syntax tree of a formula. Positions are 0-based character offsets into the formula text, so errors can point
 * at the exact place.
 */
public sealed interface Expr {

    int pos();

    int length();

    /** A number ({@link java.math.BigDecimal}), text, {@link Boolean}, or {@code null} for NULL. */
    record Literal(Object value, int pos, int length) implements Expr {
    }

    /** {@code [name]}: a dataset field, calculated field or ad hoc calculated field. */
    record FieldRef(String name, int pos, int length) implements Expr {
    }

    /** {@code -x} or {@code NOT x}. */
    record Unary(String op, Expr operand, int pos, int length) implements Expr {
    }

    /** Arithmetic ({@code + - * /}), comparison ({@code = <> < <= > >=}) or logic ({@code AND OR}). */
    record Binary(String op, Expr left, Expr right, int pos, int length) implements Expr {
    }

    /** A function call; {@code name} is upper case. */
    record Call(String name, List<Expr> args, int pos, int length) implements Expr {
        public Call {
            args = List.copyOf(args);
        }
    }

    /** {@code CASE [subject] WHEN .. THEN .. [ELSE ..] END}; {@code subject} is null for a searched CASE. */
    record Case(Expr subject, List<Expr> whens, List<Expr> thens, Expr otherwise, int pos, int length)
            implements Expr {
        public Case {
            whens = List.copyOf(whens);
            thens = List.copyOf(thens);
        }
    }

    /** {@code x IS [NOT] NULL}. */
    record IsNull(Expr operand, boolean negated, int pos, int length) implements Expr {
    }

    /** {@code x [NOT] IN (a, b, ...)}. */
    record In(Expr operand, List<Expr> values, boolean negated, int pos, int length) implements Expr {
        public In {
            values = List.copyOf(values);
        }
    }
}
