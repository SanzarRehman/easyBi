package com.easybi.datastore;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * EasyBi's managed data store: a PostgreSQL database EasyBi owns, where imported sources (CSV, Excel, REST APIs)
 * are loaded, one schema per connection. Blank {@code url}: imports are unavailable. {@code readUsername} (optional)
 * is a separate account used for queries; when blank the main account is used with read-only sessions.
 */
@ConfigurationProperties("easybi.datastore")
public record DatastoreProperties(String url, String username, String password, String readUsername,
                                  String readPassword, Integer maxPoolSize, Integer statementTimeoutSeconds) {

    public DatastoreProperties {
        maxPoolSize = maxPoolSize == null ? 4 : Math.clamp(maxPoolSize, 1, 64);
        statementTimeoutSeconds = statementTimeoutSeconds == null ? 120 : Math.clamp(statementTimeoutSeconds, 1, 3600);
    }

    public boolean configured() {
        return url != null && !url.isBlank();
    }
}
