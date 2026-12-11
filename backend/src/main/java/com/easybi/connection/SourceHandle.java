package com.easybi.connection;

import com.easybi.catalog.scan.MetadataAdapter;
import com.easybi.catalog.scan.SchemaFilter;
import com.easybi.connector.dialect.SqlDialect;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Everything needed to query or scan one connection: its read-only pool, the SQL dialect of its engine, how its
 * catalog is read, and how many queries may run against it at once.
 */
public record SourceHandle(long connectionId, String key, String type, SqlDialect dialect, JdbcClient jdbc,
                           int maxConcurrency, MetadataAdapter metadataAdapter, SchemaFilter schemaFilter) {
}
