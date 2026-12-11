package com.easybi.connector;

import java.util.List;
import java.util.Set;

/**
 * A kind of data source EasyBi can connect to (the connector SPI). Every implementation is a Spring bean; the
 * {@link ConnectorRegistry} finds them, so adding Oracle, Snowflake or BigQuery means adding one class (plus a
 * {@link com.easybi.connector.dialect.SqlDialect} and a metadata adapter for live databases), without touching the
 * connection API, the catalog or the query engine.
 *
 * <p>A type is either a {@link LiveDatabaseConnector} (queried in place) or an {@link ImportConnector} (copied into
 * EasyBi's managed data store).
 */
public interface ConnectorType {

    /** Stable identifier stored with each connection, e.g. {@code POSTGRESQL}. */
    String id();

    String displayName();

    /** One sentence for the "Get data" screen. */
    String description();

    ConnectorCategory category();

    Set<ConnectorCapability> capabilities();

    /** Connection settings, secrets included (marked {@code secret}). */
    List<FieldDescriptor> fields();

    /** Settings of each imported table (parse options, API request); empty for live databases. */
    default List<FieldDescriptor> tableFields() {
        return List.of();
    }

    /** Whether people create connections of this type (Get data); false for ones EasyBI creates itself. */
    default boolean creatable() {
        return true;
    }

    /** Names of the secret settings. */
    default Set<String> secretNames() {
        return fields().stream().filter(FieldDescriptor::secret).map(FieldDescriptor::name)
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
    }
}
