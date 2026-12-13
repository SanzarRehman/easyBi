package com.easybi.connector;

/**
 * A source whose data is copied into EasyBi's managed data store (one schema per connection, {@code conn_<key>}).
 * Once imported, tables are queried like any PostgreSQL table, so datasets, reports, row and column security and
 * the AI work unchanged.
 */
public interface ImportConnector extends ConnectorType {

    /** How the tables of this connection get their data. */
    enum SourceKind { CSV, EXCEL, REST_API, DATABASE, GOOGLE_SHEETS, BIGQUERY, ATHENA }

    SourceKind sourceKind();

    /** Whether tables can be reloaded on a schedule (APIs) or only by uploading again (files). */
    default boolean schedulable() {
        return capabilities().contains(ConnectorCapability.REFRESH_SCHEDULE);
    }
}
