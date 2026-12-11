package com.easybi.source;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * The bootstrap source: a PostgreSQL database configured by properties (SRC-01, SRC-05). On startup it is registered
 * as the connection with key {@code id} (origin PROPERTIES), so canonical ids built on it never change. Leave
 * {@code url} blank to configure every source through the connections API instead. Credentials come from the
 * environment or a secrets manager, never from source control (SRC-02).
 */
@Validated
@ConfigurationProperties("easybi.source")
public record SourceProperties(
        @NotBlank @Pattern(regexp = "[a-z0-9][a-z0-9_-]{0,59}") String id,
        @Pattern(regexp = "(jdbc:postgresql://.+)?", message = "only PostgreSQL sources are supported") String url,
        String username,
        String password,
        @Min(1) @Max(64) int maxPoolSize,
        @Min(1) @Max(3600) int statementTimeoutSeconds,
        List<String> includeSchemas,
        List<String> excludeSchemas) {

    public SourceProperties {
        includeSchemas = clean(includeSchemas);
        excludeSchemas = clean(excludeSchemas);
    }

    public boolean configured() {
        return url != null && !url.isBlank();
    }

    private static List<String> clean(List<String> patterns) {
        return patterns == null ? List.of() : patterns.stream().map(String::trim).filter(p -> !p.isEmpty()).toList();
    }
}
