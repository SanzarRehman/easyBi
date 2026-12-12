package com.easybi.knowledge;

import com.easybi.common.ApiException;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;

/**
 * Reads a join typed by a person: {@code orders.customer_id = customer.id}, {@code sales.orders.customer_id =
 * sales.customer.id}, or several columns as {@code orders.(a, b) = other.(x, y)}. Names may be double-quoted
 * ({@code "My Table".id}). It only parses; the tables and columns are checked against the catalog afterwards.
 */
public final class JoinText {

    /** One side: an optional schema, the table and its columns, in pairing order. */
    public record Side(String schema, String table, List<String> columns) {
    }

    public record Parsed(Side left, Side right) {
    }

    private static final String NAME = "(?:\"[^\"]+\"|[\\p{L}_][\\p{L}\\p{N}_$]*)";
    private static final Pattern SIDE = Pattern.compile(
            "^\\s*(?:(" + NAME + ")\\s*\\.\\s*)?(" + NAME + ")\\s*\\.\\s*(?:\\(([^)]*)\\)|(" + NAME + "))\\s*$");
    private static final Pattern COLUMN = Pattern.compile("^\\s*(" + NAME + ")\\s*$");
    static final int MAX_LENGTH = 1000;

    private JoinText() {
    }

    public static Parsed parse(String text) {
        if (text == null || text.isBlank()) {
            throw bad("Type a join as table.column = table.column");
        }
        if (text.length() > MAX_LENGTH) {
            throw bad("The join text is too long");
        }
        String[] sides = text.split("=", -1);
        if (sides.length != 2) {
            throw bad("A join has exactly one '=': table.column = table.column");
        }
        Side left = side(sides[0]);
        Side right = side(sides[1]);
        if (left.columns().size() != right.columns().size()) {
            throw bad("Both sides of the join need the same number of columns");
        }
        return new Parsed(left, right);
    }

    private static Side side(String text) {
        Matcher m = SIDE.matcher(text);
        if (!m.matches()) {
            throw bad("Could not read '" + text.trim() + "': write [schema.]table.column, or table.(a, b) for "
                    + "several columns");
        }
        List<String> columns = new ArrayList<>();
        if (m.group(3) != null) {
            for (String part : m.group(3).split(",", -1)) {
                Matcher c = COLUMN.matcher(part);
                if (!c.matches()) {
                    throw bad("Could not read the column list '(" + m.group(3) + ")'");
                }
                columns.add(unquote(c.group(1)));
            }
        } else {
            columns.add(unquote(m.group(4)));
        }
        return new Side(m.group(1) == null ? null : unquote(m.group(1)), unquote(m.group(2)), List.copyOf(columns));
    }

    private static String unquote(String name) {
        return name.startsWith("\"") ? name.substring(1, name.length() - 1) : name;
    }

    private static ApiException bad(String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, message);
    }
}
