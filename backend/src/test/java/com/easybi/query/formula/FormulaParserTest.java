package com.easybi.query.formula;

import com.easybi.common.ApiError;
import com.easybi.common.ApiErrorsException;
import com.easybi.query.formula.Expr.Binary;
import com.easybi.query.formula.Expr.Call;
import com.easybi.query.formula.Expr.Case;
import com.easybi.query.formula.Expr.FieldRef;
import com.easybi.query.formula.Expr.In;
import com.easybi.query.formula.Expr.IsNull;
import com.easybi.query.formula.Expr.Literal;
import com.easybi.query.formula.Expr.Unary;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FormulaParserTest {

    /** A compact rendering of a tree, for readable assertions. */
    private static String tree(Expr e) {
        return switch (e) {
            case Literal l -> l.value() == null ? "NULL" : l.value() instanceof String s ? "'" + s + "'"
                    : String.valueOf(l.value());
            case FieldRef r -> "[" + r.name() + "]";
            case Unary u -> "(" + u.op() + " " + tree(u.operand()) + ")";
            case Binary b -> "(" + tree(b.left()) + " " + b.op() + " " + tree(b.right()) + ")";
            case Call c -> c.name() + "(" + String.join(", ", c.args().stream().map(FormulaParserTest::tree).toList())
                    + ")";
            case Case c -> {
                StringBuilder s = new StringBuilder("CASE");
                if (c.subject() != null) {
                    s.append(' ').append(tree(c.subject()));
                }
                for (int i = 0; i < c.whens().size(); i++) {
                    s.append(" WHEN ").append(tree(c.whens().get(i))).append(" THEN ").append(tree(c.thens().get(i)));
                }
                if (c.otherwise() != null) {
                    s.append(" ELSE ").append(tree(c.otherwise()));
                }
                yield s.append(" END").toString();
            }
            case IsNull n -> "(" + tree(n.operand()) + (n.negated() ? " IS NOT NULL)" : " IS NULL)");
            case In in -> "(" + tree(in.operand()) + (in.negated() ? " NOT IN " : " IN ") + "("
                    + String.join(", ", in.values().stream().map(FormulaParserTest::tree).toList()) + "))";
        };
    }

    private static String parse(String formula) {
        return tree(FormulaParser.parse(formula));
    }

    private static ApiError error(String formula) {
        try {
            FormulaParser.parse(formula);
        } catch (ApiErrorsException e) {
            assertThat(e.status()).isEqualTo(HttpStatus.BAD_REQUEST);
            assertThat(e.errors()).hasSize(1);
            return e.errors().getFirst();
        }
        throw new AssertionError("expected an error for " + formula);
    }

    @Test
    void operatorsBindByPrecedenceAndLeftToRight() {
        assertThat(parse("[a] + [b] * 2 - 1")).isEqualTo("(([a] + ([b] * 2)) - 1)");
        assertThat(parse("([a] + [b]) * 2 / 4")).isEqualTo("((([a] + [b]) * 2) / 4)");
        assertThat(parse("- - [a]")).isEqualTo("(- (- [a]))");
        assertThat(parse("[a] > 1 AND [b] < 2 OR NOT [c] = 3"))
                .isEqualTo("((([a] > 1) AND ([b] < 2)) OR (NOT ([c] = 3)))");
        assertThat(parse("[a] != 1")).isEqualTo("([a] <> 1)");
        assertThat(parse("[a] >= 1 and [a] <= 2 or [a] <> 3")).isEqualTo("((([a] >= 1) AND ([a] <= 2)) OR ([a] <> 3))");
    }

    @Test
    void literalsFieldsAndFunctions() {
        assertThat(parse("'it''s' ")).isEqualTo("'it's'");
        assertThat(parse(".5 + 10.25")).isEqualTo("(0.5 + 10.25)");
        assertThat(parse("true OR false")).isEqualTo("(true OR false)");
        assertThat(parse("[ Order total ]")).isEqualTo("[Order total]");
        assertThat(parse("coalesce([a], null, 'x')")).isEqualTo("COALESCE([a], NULL, 'x')");
        assertThat(parse("count()")).isEqualTo("COUNT()");
        assertThat(parse("[d] IS NOT NULL")).isEqualTo("([d] IS NOT NULL)");
        assertThat(parse("[d] is null")).isEqualTo("([d] IS NULL)");
        assertThat(parse("[s] NOT IN ('a', 'b')")).isEqualTo("([s] NOT IN ('a', 'b'))");
        assertThat(parse("[s] in (1)")).isEqualTo("([s] IN (1))");
        assertThat(FormulaParser.parse("[s] IN (1)") instanceof In in && !in.negated()).isTrue();
        assertThat(((Literal) FormulaParser.parse("12.50")).value()).isEqualTo(new BigDecimal("12.50"));
    }

    @Test
    void caseExpressionsSearchedAndSimple() {
        assertThat(parse("CASE WHEN [a] > 1 THEN 'big' WHEN [a] > 0 THEN 'small' ELSE 'none' END"))
                .isEqualTo("CASE WHEN ([a] > 1) THEN 'big' WHEN ([a] > 0) THEN 'small' ELSE 'none' END");
        assertThat(parse("case [s] when 'a' then 1 end")).isEqualTo("CASE [s] WHEN 'a' THEN 1 END");
    }

    @Test
    void nodesKnowWhereTheyAreInTheFormula() {
        Binary sum = (Binary) FormulaParser.parse("SUM([units]) + [nope]");
        assertThat(sum.pos()).isZero();
        assertThat(sum.length()).isEqualTo(21);
        assertThat(sum.right().pos()).isEqualTo(15);
        assertThat(sum.right().length()).isEqualTo(6);
        Call call = (Call) sum.left();
        assertThat(call.length()).isEqualTo(12);
        assertThat(call.args().getFirst().pos()).isEqualTo(4);
        Case c = (Case) FormulaParser.parse("  CASE WHEN TRUE THEN 1 END ");
        assertThat(c.pos()).isEqualTo(2);
        assertThat(c.length()).isEqualTo(25);
        IsNull n = (IsNull) FormulaParser.parse("[a] IS NULL");
        assertThat(n.length()).isEqualTo(11);
        Unary u = (Unary) FormulaParser.parse("NOT [a]");
        assertThat(u.length()).isEqualTo(7);
    }

    @Test
    void syntaxErrorsPointAtTheProblem() {
        ApiError end = error("[units] +");
        assertThat(end.code()).isEqualTo("SYNTAX_ERROR");
        assertThat(end.position()).isEqualTo(8);
        assertThat(end.message()).isEqualTo("Expected a value, a [field] or a function but found the end of the formula");

        ApiError bare = error("units * 2");
        assertThat(bare.position()).isZero();
        assertThat(bare.length()).isEqualTo(5);
        assertThat(bare.message()).contains("[units]");

        assertThat(error("[a] = 1 = 2").message()).contains("chained");
        assertThat(error("[a] = 1 = 2").position()).isEqualTo(8);
        assertThat(error("[a").message()).contains("closing ']'");
        assertThat(error("[ ]").message()).contains("between the brackets");
        assertThat(error("[a[b]").code()).isEqualTo("SYNTAX_ERROR");
        assertThat(error("'abc").message()).contains("closing quote");
        assertThat(error("[a] ; 1").message()).isEqualTo("Unexpected character ';'");
        assertThat(error("[a] 1").message()).contains("an operator or the end").contains("'1'");
        assertThat(error("([a]").message()).contains("')'");
        assertThat(error("SUM([a]").message()).contains("to close SUM(");
        assertThat(error("[a] IS 1").message()).contains("NULL after IS");
        assertThat(error("[a] IN 1").message()).contains("'(' after IN");
        assertThat(error("[a] IN (1, 2").message()).contains("close the IN list");
        assertThat(error("CASE [a] END").message()).contains("Expected WHEN");
        assertThat(error("CASE WHEN [a] 1 END").message()).contains("THEN");
        assertThat(error("CASE WHEN [a] THEN 1").message()).contains("END to close CASE");
        assertThat(error("AND [a]").message()).contains("found 'AND'");
        assertThat(error(") + 1").message()).contains("found ')'");
        assertThat(error("1" + "0".repeat(40)).message()).contains("too long");
    }

    @Test
    void sizeAndDepthAreBounded() {
        ApiError empty = error("  ");
        assertThat(empty.code()).isEqualTo("EMPTY_FORMULA");
        assertThat(error(null).code()).isEqualTo("EMPTY_FORMULA");
        assertThat(error("[a] + " + "1".repeat(FormulaParser.MAX_LENGTH)).code()).isEqualTo("FORMULA_TOO_LONG");

        ApiError deep = error("(".repeat(50) + "[a]" + ")".repeat(50));
        assertThat(deep.code()).isEqualTo("FORMULA_TOO_COMPLEX");
        assertThat(deep.message()).contains("nested too deeply");
        assertThat(error("NOT ".repeat(50) + "[a]").code()).isEqualTo("FORMULA_TOO_COMPLEX");
        assertThat(error("-".repeat(50) + "[a]").code()).isEqualTo("FORMULA_TOO_COMPLEX");

        ApiError wide = error(String.join(" + ", java.util.Collections.nCopies(300, "[a]")));
        assertThat(wide.code()).isEqualTo("FORMULA_TOO_COMPLEX");
        assertThat(wide.message()).contains("too long");
        assertThat(parse(String.join(" + ", java.util.Collections.nCopies(3, "[a]")))).isEqualTo("(([a] + [a]) + [a])");
    }

    @Test
    void errorsKeepTheirShape() {
        assertThatThrownBy(() -> FormulaParser.parse("1 +")).isInstanceOf(ApiErrorsException.class)
                .hasMessageContaining("Expected");
        ApiErrorsException e = new ApiErrorsException(HttpStatus.BAD_REQUEST, "X", "m").withPath("p").withField("f");
        assertThat(e.errors()).containsExactly(new ApiError("X", "m", "p", "f", null, null));
        assertThat(e.withField("g").errors().getFirst().field()).as("the innermost field wins").isEqualTo("f");
        assertThat(new ApiErrorsException(HttpStatus.CONFLICT, List.of(ApiError.of("A", "a"), ApiError.of("B", "b")))
                .getMessage()).isEqualTo("a");
    }
}
