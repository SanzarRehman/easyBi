package com.easybi.virtualtable;

import com.easybi.common.ApiError;
import com.easybi.common.ApiErrorsException;
import com.easybi.common.ApiException;
import com.easybi.connection.DataConnection;
import com.easybi.connection.SourceRegistry;
import com.easybi.connector.dialect.SqlDialect;
import com.easybi.connector.dialect.SqlServerDialect;
import com.easybi.virtualtable.VirtualTableApi.Column;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * Finds the columns of a custom SQL table by running its SELECT wrapped so it returns no row
 * ({@code LIMIT 0}, {@code TOP 0}), in a read-only transaction that is rolled back, with a statement timeout.
 */
@Component
public class ColumnDiscovery {

    static final int MAX_COLUMNS = 1000;

    private final SourceRegistry sources;
    private final int timeoutSeconds;

    public ColumnDiscovery(SourceRegistry sources,
                           @Value("${easybi.virtual-tables.discovery-timeout-seconds:30}") int timeoutSeconds) {
        this.sources = sources;
        this.timeoutSeconds = Math.clamp(timeoutSeconds, 1, 600);
    }

    /** The SQL as the source engine runs it to learn the columns. */
    static String probe(String sql, SqlDialect dialect) {
        if (dialect instanceof SqlServerDialect) {
            return "select top 0 * from (\n" + sql + "\n) as " + dialect.quote("v");
        }
        return "select * from (\n" + sql + "\n) as " + dialect.quote("v") + " limit 0";
    }

    public List<Column> discover(DataConnection connection, String sql) {
        try {
            return sources.inReadOnlyTransaction(connection, (c, dialect) -> run(c, dialect, sql));
        } catch (SQLException e) {
            throw new ApiErrorsException(HttpStatus.BAD_REQUEST, new ApiError("SQL_FAILED", "The source could not "
                    + "run the SQL: " + SourceRegistry.safeMessage(e, Map.of()), "sql", null, null, null));
        } catch (ApiException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "The source could not be reached: "
                    + SourceRegistry.safeMessage(e, Map.of()));
        }
    }

    private List<Column> run(Connection c, SqlDialect dialect, String sql) throws SQLException {
        try (PreparedStatement statement = c.prepareStatement(probe(sql, dialect))) {
            statement.setQueryTimeout(timeoutSeconds);
            statement.setMaxRows(1);
            try (ResultSet rs = statement.executeQuery()) {
                return columns(rs.getMetaData());
            }
        }
    }

    static List<Column> columns(ResultSetMetaData meta) throws SQLException {
        int count = meta.getColumnCount();
        if (count > MAX_COLUMNS) {
            throw invalid("The SQL returns more than " + MAX_COLUMNS + " columns");
        }
        List<Column> columns = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (int i = 1; i <= count; i++) {
            String name = meta.getColumnLabel(i);
            if (name == null || name.isBlank() || name.equals("?column?") || name.length() > 128) {
                throw invalid("Column " + i + " has no usable name; give every computed column a name with AS");
            }
            if (!seen.add(name.toLowerCase(Locale.ROOT))) {
                throw invalid("Two columns are named '" + name + "'; give them different names with AS");
            }
            columns.add(new Column(name, typeName(meta.getColumnType(i), meta.getColumnTypeName(i)),
                    meta.isNullable(i) != ResultSetMetaData.columnNoNulls));
        }
        return columns;
    }

    /** A catalog type name the rest of EasyBI understands ({@code DataKind.of}). */
    static String typeName(int jdbcType, String engineType) {
        String engine = engineType == null ? "" : engineType.toLowerCase(Locale.ROOT);
        return switch (jdbcType) {
            case Types.BOOLEAN -> "boolean";
            case Types.BIT -> engine.startsWith("bit") && !engine.equals("bit") || engine.equals("varbit")
                    ? "text" : "boolean";
            case Types.TINYINT, Types.SMALLINT -> "smallint";
            case Types.INTEGER -> "integer";
            case Types.BIGINT -> "bigint";
            case Types.NUMERIC, Types.DECIMAL -> "numeric";
            case Types.REAL, Types.FLOAT, Types.DOUBLE -> "double";
            case Types.DATE -> "date";
            case Types.TIMESTAMP, Types.TIMESTAMP_WITH_TIMEZONE -> "timestamp";
            case Types.TIME, Types.TIME_WITH_TIMEZONE -> "time";
            default -> engine.isBlank() ? "text" : engine;
        };
    }

    private static ApiErrorsException invalid(String message) {
        return new ApiErrorsException(HttpStatus.BAD_REQUEST, new ApiError("INVALID_COLUMNS", message, "sql", null,
                null, null));
    }
}
