package com.easybi.connector;

import com.easybi.catalog.scan.MetadataAdapter;
import com.easybi.catalog.scan.SchemaFilter;
import com.easybi.connector.dialect.SqlDialect;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * A database queried in place, read-only. Implementations say how to connect ({@link #jdbcSpec}), how EasyBi's SQL
 * looks on the engine ({@link #dialect}) and how its catalog is read ({@link #metadataAdapter}).
 */
public interface LiveDatabaseConnector extends ConnectorType {

    int DEFAULT_MAX_CONNECTIONS = 4;
    int DEFAULT_STATEMENT_TIMEOUT_SECONDS = 120;
    int CONNECT_TIMEOUT_SECONDS = 10;

    /** JDBC URL and driver properties for normalized settings and decrypted secrets. */
    JdbcSpec jdbcSpec(Map<String, Object> config, Map<String, String> secrets);

    SqlDialect dialect();

    MetadataAdapter metadataAdapter(JdbcClient jdbc);

    /** A query returning one text value: the server's version. */
    String versionQuery();

    /** Schemas to scan, from the include/exclude settings (and the database, where it names the schema). */
    default SchemaFilter schemaFilter(Map<String, Object> config) {
        return new SchemaFilter(ConnectorFields.stringList(config, "includeSchemas"),
                ConnectorFields.stringList(config, "excludeSchemas"));
    }

    default int maxConnections(Map<String, Object> config) {
        return (int) ConnectorFields.number(config, "maxConnections", DEFAULT_MAX_CONNECTIONS);
    }

    default int statementTimeoutSeconds(Map<String, Object> config) {
        return (int) ConnectorFields.number(config, "statementTimeoutSeconds", DEFAULT_STATEMENT_TIMEOUT_SECONDS);
    }

    /** Settings every live database has after its own: schema filters, pool size and statement timeout. */
    static List<FieldDescriptor> commonFields() {
        return List.of(
                FieldDescriptor.list("includeSchemas", "Include schemas",
                        "Schema name patterns to scan (SQL LIKE: % and _). Empty: every non-system schema."),
                FieldDescriptor.list("excludeSchemas", "Exclude schemas",
                        "Schema name patterns to skip. Exclusion wins over inclusion."),
                FieldDescriptor.number("maxConnections", "Max connections", false,
                        (long) DEFAULT_MAX_CONNECTIONS, 1, 32,
                        "Connections EasyBi may open to this database at once.").inAdvanced(),
                FieldDescriptor.number("statementTimeoutSeconds", "Query timeout (seconds)", false,
                        (long) DEFAULT_STATEMENT_TIMEOUT_SECONDS, 1, 3600,
                        "Queries running longer are cancelled.").inAdvanced());
    }
}
