package com.easybi.virtualtable;

import com.easybi.common.ApiError;
import com.easybi.common.ApiErrorsException;
import com.easybi.connector.dialect.MySqlDialect;
import com.easybi.connector.dialect.SqlDialect;
import com.easybi.connector.dialect.SqlServerDialect;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import net.sf.jsqlparser.JSQLParserException;
import net.sf.jsqlparser.parser.CCJSqlParserUtil;
import net.sf.jsqlparser.statement.Statement;
import net.sf.jsqlparser.statement.Statements;
import net.sf.jsqlparser.statement.select.ParenthesedSelect;
import net.sf.jsqlparser.statement.select.PlainSelect;
import net.sf.jsqlparser.statement.select.Select;
import net.sf.jsqlparser.statement.select.WithItem;
import net.sf.jsqlparser.util.TablesNamesFinder;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.NamedParameterUtils;

/**
 * Checks the SQL text of a custom SQL table: exactly one read-only SELECT (CTEs, subqueries and window functions
 * allowed). Two independent checks must both pass:
 * <ol>
 *   <li>A tokenizer that knows each engine's quoting and comments looks at the words outside strings and comments:
 *       no data-changing or locking keywords, no INTO, no second statement, no parameters, no MySQL executable
 *       comments, and no call of a side-effecting function (sleep, locks, file access, sequences, remote
 *       queries...). Backslash escapes in strings are tokenized both ways (an engine may or may not honour them),
 *       and either reading failing rejects the text.</li>
 *   <li>JSqlParser parses the text: it must be a single SELECT, its CTEs must be SELECTs, and it must not select
 *       INTO or lock rows. SQL Server cannot nest a WITH clause or an unlimited ORDER BY in a derived table, so
 *       those are refused there with a clear message.</li>
 * </ol>
 * This is not the only safeguard: the text always runs read-only (read-only sessions and transactions), with a
 * statement timeout and a row limit, as the connection's own read-only account.
 */
public final class CustomSql {

    public static final int MAX_LENGTH = 20_000;

    /**
     * {@code sql}: the text as written (no trailing semicolons), kept for people; {@code runnable}: the same text
     * with every comment blanked out, which is what EasyBI embeds and runs (so no comment style the engine knows
     * and EasyBI's parameter binding does not, such as MySQL {@code #}, can hide anything); {@code tables} it reads.
     */
    public record Checked(String sql, String runnable, List<String> tables) {
    }

    private static final Set<String> STATEMENT_WORDS = Set.of("insert", "update", "delete", "merge", "truncate",
            "drop", "alter", "create", "grant", "revoke", "exec", "execute", "into", "upsert", "rename");

    private static final Set<String> LOCK_HINTS = Set.of("updlock", "xlock", "holdlock", "tablockx", "tablock");

    private static final Set<String> FORBIDDEN_FUNCTIONS = Set.of(
            // PostgreSQL
            "pg_terminate_backend", "pg_cancel_backend", "pg_reload_conf", "pg_rotate_logfile", "pg_promote",
            "pg_switch_wal", "pg_create_restore_point", "pg_start_backup", "pg_stop_backup", "pg_backup_start",
            "pg_backup_stop", "pg_notify", "set_config", "nextval", "setval", "pg_read_file",
            "pg_read_binary_file", "pg_ls_dir", "pg_stat_file", "pg_file_write", "query_to_xml",
            "query_to_xml_and_xmlschema", "query_to_xmlschema", "cursor_to_xml", "pg_import_system_collations",
            "txid_current", "pg_current_xact_id",
            // MySQL / MariaDB
            "sleep", "benchmark", "get_lock", "release_lock", "release_all_locks", "load_file", "master_pos_wait",
            "source_pos_wait", "sys_exec", "sys_eval",
            // SQL Server
            "openrowset", "opendatasource", "openquery", "waitfor");

    private static final List<String> FORBIDDEN_PREFIXES = List.of("pg_sleep", "pg_advisory", "pg_try_advisory",
            "lo_", "dblink", "pg_stat_reset", "pg_replication", "pg_create_", "pg_drop_", "pg_logical", "xp_",
            "sp_");

    private CustomSql() {
    }

    /** Checks {@code sql} for the engine of {@code dialect}; 400 with a code, the path "sql" and the position. */
    public static Checked check(String sql, SqlDialect dialect) {
        if (sql == null || sql.isBlank()) {
            throw error("EMPTY_SQL", "Write the SELECT statement of the custom SQL table", null);
        }
        if (sql.length() > MAX_LENGTH) {
            throw error("SQL_TOO_LONG", "The SQL is too long (max " + MAX_LENGTH + " characters)", null);
        }
        if (sql.indexOf('\0') >= 0) {
            throw error("INVALID_SQL", "The SQL contains a NUL character", null);
        }
        // Engines disagree on what control characters end (MySQL: '--' then any control character starts a
        // comment), so the checks here could read the SQL differently from the engine: none are allowed.
        for (int i = 0; i < sql.length(); i++) {
            char c = sql.charAt(i);
            if ((c < 0x20 && c != '\t' && c != '\n' && c != '\r') || c == 0x7f) {
                throw error("INVALID_SQL", "The SQL contains a control character", i);
            }
        }
        Flavor flavor = flavor(dialect);
        String text = withoutTrailingSemicolons(sql);
        checkReadings(text, flavor);
        String runnable = withoutComments(text, flavor).stripTrailing();
        if (runnable.isBlank()) {
            throw error("EMPTY_SQL", "Write the SELECT statement of the custom SQL table", null);
        }
        checkReadings(runnable, flavor);
        checkParameters(runnable);
        List<String> tables = parse(runnable, flavor);
        return new Checked(text, runnable, tables);
    }

    /**
     * Every reading of the text (with and without backslash escapes) passes the token checks. A reading in which
     * a quote or comment never closes cannot be the engine's (it would refuse the text), so it is skipped.
     */
    private static void checkReadings(String text, Flavor flavor) {
        ApiErrorsException unreadable = null;
        int readable = 0;
        for (boolean backslash : new boolean[] {false, true}) {
            List<Token> tokens;
            try {
                tokens = tokens(text, flavor, backslash);
            } catch (ApiErrorsException e) {
                if (!"INVALID_SQL".equals(e.errors().getFirst().code())) {
                    throw e;
                }
                unreadable = unreadable == null ? e : unreadable;
                continue;
            }
            readable++;
            checkTokens(tokens);
        }
        if (readable == 0) {
            throw unreadable;
        }
    }

    // ---- tokens -------------------------------------------------------------------------------------------------

    enum Flavor { POSTGRES, MYSQL, SQLSERVER }

    enum Kind { WORD, QUOTED, STRING, SYMBOL }

    record Token(Kind kind, String text, int position) {
        boolean word(String w) {
            return kind == Kind.WORD && text.equals(w);
        }

        boolean symbol(char c) {
            return kind == Kind.SYMBOL && text.length() == 1 && text.charAt(0) == c;
        }
    }

    static Flavor flavor(SqlDialect dialect) {
        return dialect instanceof SqlServerDialect ? Flavor.SQLSERVER
                : dialect instanceof MySqlDialect ? Flavor.MYSQL : Flavor.POSTGRES;
    }

    /**
     * Splits the text into words (lower case), quoted identifiers, strings and symbols, leaving out comments.
     * {@code backslash}: whether a backslash escapes the next character inside a string.
     */
    static List<Token> tokens(String sql, Flavor flavor, boolean backslash) {
        List<Token> tokens = new ArrayList<>();
        int n = sql.length();
        int i = 0;
        while (i < n) {
            char c = sql.charAt(i);
            if (Character.isWhitespace(c)) {
                i++;
            } else if (c == '-' && i + 1 < n && sql.charAt(i + 1) == '-'
                    && (flavor != Flavor.MYSQL || i + 2 >= n || Character.isWhitespace(sql.charAt(i + 2)))) {
                i = lineEnd(sql, i);
            } else if (c == '#' && flavor == Flavor.MYSQL) {
                i = lineEnd(sql, i);
            } else if (c == '/' && i + 1 < n && sql.charAt(i + 1) == '*') {
                if (i + 2 < n && sql.charAt(i + 2) == '!') {
                    throw error("EXECUTABLE_COMMENT", "MySQL executable comments (/*! ... */) are not allowed", i);
                }
                i = commentEnd(sql, i, flavor != Flavor.MYSQL);
            } else if (c == '\'') {
                int end = stringEnd(sql, i, '\'', backslash);
                tokens.add(new Token(Kind.STRING, sql.substring(i, end), i));
                i = end;
            } else if (c == '"') {
                int end = stringEnd(sql, i, '"', backslash && flavor == Flavor.MYSQL);
                tokens.add(new Token(Kind.QUOTED, unquote(sql.substring(i + 1, end - 1), '"'), i));
                i = end;
            } else if (c == '`' && flavor == Flavor.MYSQL) {
                int end = stringEnd(sql, i, '`', false);
                tokens.add(new Token(Kind.QUOTED, unquote(sql.substring(i + 1, end - 1), '`'), i));
                i = end;
            } else if (c == '[' && flavor == Flavor.SQLSERVER) {
                int end = stringEnd(sql, i, ']', false);
                tokens.add(new Token(Kind.QUOTED, unquote(sql.substring(i + 1, end - 1), ']'), i));
                i = end;
            } else if (c == '$' && flavor == Flavor.POSTGRES && dollarTag(sql, i) != null) {
                String tag = dollarTag(sql, i);
                int close = sql.indexOf(tag, i + tag.length());
                if (close < 0) {
                    throw error("INVALID_SQL", "A dollar-quoted string is not closed", i);
                }
                tokens.add(new Token(Kind.STRING, sql.substring(i, close + tag.length()), i));
                i = close + tag.length();
            } else if (Character.isLetter(c) || c == '_' || c == '@' || (c == '#' && flavor == Flavor.SQLSERVER)) {
                int end = i + 1;
                while (end < n && (Character.isLetterOrDigit(sql.charAt(end)) || sql.charAt(end) == '_'
                        || sql.charAt(end) == '$' || sql.charAt(end) == '@' || sql.charAt(end) == '#')) {
                    end++;
                }
                tokens.add(new Token(Kind.WORD, sql.substring(i, end).toLowerCase(Locale.ROOT), i));
                i = end;
            } else if (Character.isDigit(c)) {
                int end = i + 1;
                while (end < n && (Character.isLetterOrDigit(sql.charAt(end)) || sql.charAt(end) == '.')) {
                    end++;
                }
                i = end;
            } else {
                tokens.add(new Token(Kind.SYMBOL, String.valueOf(c), i));
                i++;
            }
        }
        return tokens;
    }

    /** The text with every comment blanked out (same length), for the parser, which knows fewer comment styles. */
    static String withoutComments(String sql, Flavor flavor) {
        StringBuilder out = new StringBuilder(sql);
        int n = sql.length();
        int i = 0;
        boolean backslash = flavor == Flavor.MYSQL;
        while (i < n) {
            char c = sql.charAt(i);
            int end;
            if (c == '-' && i + 1 < n && sql.charAt(i + 1) == '-'
                    && (flavor != Flavor.MYSQL || i + 2 >= n || Character.isWhitespace(sql.charAt(i + 2)))) {
                end = lineEnd(sql, i);
                blank(out, i, end);
            } else if (c == '#' && flavor == Flavor.MYSQL) {
                end = lineEnd(sql, i);
                blank(out, i, end);
            } else if (c == '/' && i + 1 < n && sql.charAt(i + 1) == '*') {
                end = commentEnd(sql, i, flavor != Flavor.MYSQL);
                blank(out, i, end);
            } else if (c == '\'' || c == '"' && flavor == Flavor.MYSQL) {
                end = stringEnd(sql, i, c, backslash);
            } else if (c == '"') {
                end = stringEnd(sql, i, '"', false);
            } else if (c == '`' && flavor == Flavor.MYSQL) {
                end = stringEnd(sql, i, '`', false);
            } else if (c == '[' && flavor == Flavor.SQLSERVER) {
                end = stringEnd(sql, i, ']', false);
            } else if (c == '$' && flavor == Flavor.POSTGRES && dollarTag(sql, i) != null) {
                String tag = dollarTag(sql, i);
                int close = sql.indexOf(tag, i + tag.length());
                end = close < 0 ? n : close + tag.length();
            } else {
                end = i + 1;
            }
            i = end;
        }
        return out.toString();
    }

    private static void blank(StringBuilder out, int from, int to) {
        for (int k = from; k < to; k++) {
            if (out.charAt(k) != '\n') {
                out.setCharAt(k, ' ');
            }
        }
    }

    private static int lineEnd(String sql, int from) {
        int end = sql.indexOf('\n', from);
        return end < 0 ? sql.length() : end + 1;
    }

    private static int commentEnd(String sql, int from, boolean nested) {
        int depth = 0;
        int i = from;
        while (i < sql.length() - 1) {
            if (sql.charAt(i) == '/' && sql.charAt(i + 1) == '*') {
                depth = nested || depth == 0 ? depth + 1 : depth;
                i += 2;
            } else if (sql.charAt(i) == '*' && sql.charAt(i + 1) == '/') {
                depth--;
                i += 2;
                if (depth == 0) {
                    return i;
                }
            } else {
                i++;
            }
        }
        throw error("INVALID_SQL", "A /* comment */ is not closed", from);
    }

    /** End (exclusive) of a quoted section opened at {@code from}; a doubled quote stays inside. */
    private static int stringEnd(String sql, int from, char close, boolean backslash) {
        int i = from + 1;
        while (i < sql.length()) {
            char c = sql.charAt(i);
            if (backslash && c == '\\') {
                i += 2;
            } else if (c == close) {
                if (i + 1 < sql.length() && sql.charAt(i + 1) == close) {
                    i += 2;
                } else {
                    return i + 1;
                }
            } else {
                i++;
            }
        }
        throw error("INVALID_SQL", "A quoted string or name is not closed", from);
    }

    private static String unquote(String inner, char close) {
        return inner.replace(String.valueOf(close) + close, String.valueOf(close));
    }

    /** {@code $tag$} starting at {@code i} (tag empty or an identifier), or null. */
    private static String dollarTag(String sql, int i) {
        int end = i + 1;
        while (end < sql.length() && (Character.isLetterOrDigit(sql.charAt(end)) || sql.charAt(end) == '_')) {
            end++;
        }
        if (end >= sql.length() || sql.charAt(end) != '$') {
            return null;
        }
        String tag = sql.substring(i, end + 1);
        return tag.length() > 2 && Character.isDigit(tag.charAt(1)) ? null : tag;
    }

    /** {@code U&} directly followed by a quoted name or string, as PostgreSQL reads a Unicode escape. */
    private static boolean unicodeEscaped(List<Token> tokens, int i) {
        if (i + 2 >= tokens.size()) {
            return false;
        }
        Token u = tokens.get(i);
        Token amp = tokens.get(i + 1);
        Token quoted = tokens.get(i + 2);
        return u.kind() == Kind.WORD && u.text().equalsIgnoreCase("u") && amp.symbol('&')
                && (quoted.kind() == Kind.QUOTED || quoted.kind() == Kind.STRING)
                && amp.position() == u.position() + 1 && quoted.position() == amp.position() + 1;
    }

    private static void checkTokens(List<Token> tokens) {
        for (int i = 0; i < tokens.size(); i++) {
            Token t = tokens.get(i);
            Token next = i + 1 < tokens.size() ? tokens.get(i + 1) : null;
            if (unicodeEscaped(tokens, i)) {
                // PostgreSQL U&"..." / U&'...' decode escapes (U&"pg_read\005ffile"), so a name checked here as
                // written could name a different function: they are not allowed at all.
                throw error("UNICODE_ESCAPE", "Unicode escape strings and names (U&\"...\", U&'...') are not "
                        + "allowed in custom SQL; write the characters themselves", t.position());
            }
            if (t.symbol(';')) {
                throw error("MULTIPLE_STATEMENTS", "Write exactly one statement (no ';' between statements)",
                        t.position());
            }
            if (t.symbol('?')) {
                throw error("PARAMETERS_NOT_ALLOWED", "Custom SQL cannot contain parameters ('?'); write the values "
                        + "into the SQL or filter in the report", t.position());
            }
            if (t.kind() == Kind.WORD && STATEMENT_WORDS.contains(t.text())) {
                throw error(t.text().equals("into") ? "SELECT_INTO" : "NOT_A_SELECT", "'"
                        + t.text().toUpperCase(Locale.ROOT) + "' is not allowed: a custom SQL table is one read-only "
                        + "SELECT (quote a column of that name)", t.position());
            }
            if (t.word("for") && next != null && (next.word("update") || next.word("share") || next.word("no")
                    || next.word("key"))) {
                throw error("LOCKING_CLAUSE", "Locking clauses (FOR UPDATE, FOR SHARE) are not allowed",
                        t.position());
            }
            if (t.word("lock") && next != null && next.word("in")) {
                throw error("LOCKING_CLAUSE", "Locking clauses (LOCK IN SHARE MODE) are not allowed", t.position());
            }
            if (t.kind() == Kind.WORD && LOCK_HINTS.contains(t.text())) {
                throw error("LOCKING_CLAUSE", "Locking table hints are not allowed", t.position());
            }
            if ((t.kind() == Kind.WORD || t.kind() == Kind.QUOTED) && next != null && next.symbol('(')) {
                String name = t.text().toLowerCase(Locale.ROOT);
                if (FORBIDDEN_FUNCTIONS.contains(name) || FORBIDDEN_PREFIXES.stream().anyMatch(name::startsWith)) {
                    throw error("FORBIDDEN_FUNCTION", "The function " + name + " is not allowed in custom SQL (it "
                            + "has side effects or reads outside the database)", t.position());
                }
            }
        }
    }

    private static String withoutTrailingSemicolons(String sql) {
        String text = sql.strip();
        while (text.endsWith(";")) {
            text = text.substring(0, text.length() - 1).strip();
        }
        if (text.isEmpty()) {
            throw error("EMPTY_SQL", "Write the SELECT statement of the custom SQL table", null);
        }
        return text;
    }

    /**
     * The text is embedded in larger statements whose values are bound by name, so it must hold no parameter of its
     * own and leave the named-parameter parser outside any quote once it ends.
     */
    private static void checkParameters(String sql) {
        if (!NamedParameterUtils.parseSqlStatementIntoString(sql).equals(sql)) {
            throw error("PARAMETERS_NOT_ALLOWED", "Custom SQL cannot contain parameters (':name' or '?'); write the "
                    + "values into the SQL, or use '::' for casts", null);
        }
        String probe = sql + "\n= :easybi_probe";
        if (!NamedParameterUtils.parseSqlStatementIntoString(probe).equals(sql + "\n= ?")) {
            throw error("UNSUPPORTED_QUOTING", "EasyBI cannot tell where a quoted part of this SQL ends (for "
                    + "example a $$-quoted string or a backslash-escaped quote containing a quote character); "
                    + "write that text with standard '...' quoting", null);
        }
    }

    // ---- parse --------------------------------------------------------------------------------------------------

    private static List<String> parse(String sql, Flavor flavor) {
        Statements statements;
        try {
            statements = CCJSqlParserUtil.parseStatements(sql, parser -> parser
                    .withSquareBracketQuotation(flavor == Flavor.SQLSERVER)
                    .withBackslashEscapeCharacter(flavor == Flavor.MYSQL)
                    .withTimeOut(5000));
        } catch (JSQLParserException e) {
            throw error("PARSE_ERROR", "The SQL could not be parsed: " + firstLine(e), null);
        }
        if (statements == null || statements.size() != 1) {
            throw error("MULTIPLE_STATEMENTS", "Write exactly one SELECT statement", null);
        }
        Statement statement = statements.getFirst();
        if (!(statement instanceof Select select)) {
            throw error("NOT_A_SELECT", "A custom SQL table is one SELECT statement", null);
        }
        if (select.getWithItemsList() != null) {
            for (WithItem<?> with : select.getWithItemsList()) {
                if (!(with.getParenthesedStatement() instanceof ParenthesedSelect)) {
                    throw error("NOT_A_SELECT", "Every WITH (common table expression) must be a SELECT", null);
                }
            }
        }
        if (select instanceof PlainSelect plain
                && (plain.getIntoTables() != null && !plain.getIntoTables().isEmpty()
                || plain.getIntoTempTable() != null)) {
            throw error("SELECT_INTO", "SELECT ... INTO is not allowed", null);
        }
        if (select.getForMode() != null) {
            throw error("LOCKING_CLAUSE", "Locking clauses (FOR UPDATE, FOR SHARE) are not allowed", null);
        }
        if (flavor == Flavor.SQLSERVER) {
            if (select.getWithItemsList() != null && !select.getWithItemsList().isEmpty()) {
                throw error("UNSUPPORTED_BY_ENGINE", "SQL Server does not allow WITH (common table expressions) "
                        + "inside a derived table; rewrite them as subqueries", null);
            }
            boolean limited = select.getOffset() != null || select.getFetch() != null
                    || select instanceof PlainSelect plain && plain.getTop() != null;
            if (select.getOrderByElements() != null && !select.getOrderByElements().isEmpty() && !limited) {
                throw error("UNSUPPORTED_BY_ENGINE", "SQL Server does not allow ORDER BY in a derived table "
                        + "without TOP or OFFSET; sort in the report instead", null);
            }
        }
        Set<String> tables = new TreeSet<>();
        try {
            for (String name : new TablesNamesFinder<Void>().getTables(statement)) {
                tables.add(name.replace("\"", "").replace("`", "").replace("[", "").replace("]", ""));
            }
        } catch (RuntimeException e) {
            // Table names only feed warnings; a construct the finder does not know must not block saving.
        }
        return List.copyOf(tables);
    }

    private static String firstLine(JSQLParserException e) {
        String message = e.getMessage() == null ? "syntax error" : e.getMessage().strip();
        if (e.getCause() != null && e.getCause().getMessage() != null) {
            message = e.getCause().getMessage().strip();
        }
        String line = message.split("\\R", 2)[0];
        return line.length() <= 300 ? line : line.substring(0, 300) + "…";
    }

    static ApiErrorsException error(String code, String message, Integer position) {
        return new ApiErrorsException(HttpStatus.BAD_REQUEST, new ApiError(code, message, "sql", null, position,
                null));
    }
}
