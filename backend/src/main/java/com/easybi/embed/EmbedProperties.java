package com.easybi.embed;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Embedding dashboards and reports in other sites ({@code easybi.embed.*}).
 *
 * @param publicEnabled            whether public embed tokens ("publish to web") can be created and used; turning it
 *                                 off stops every existing token at once
 * @param allowedOrigins           origins (besides EasyBI itself) that may frame SECURE embeds, where viewers sign
 *                                 in and see their own data; empty: only EasyBI's own pages
 * @param publicRateLimitPerMinute requests one public token may serve per minute (detail and runs), then 429
 * @param defaultExpiryDays        expiry of a new public token when none is chosen
 * @param maxExpiryDays            the longest expiry a public token may have
 */
@ConfigurationProperties("easybi.embed")
public record EmbedProperties(Boolean publicEnabled, List<String> allowedOrigins, Integer publicRateLimitPerMinute,
                              Integer defaultExpiryDays, Integer maxExpiryDays) {

    public EmbedProperties {
        publicEnabled = publicEnabled == null || publicEnabled;
        allowedOrigins = List.copyOf(Origins.normalize(allowedOrigins));
        publicRateLimitPerMinute = publicRateLimitPerMinute == null ? 120 : Math.clamp(publicRateLimitPerMinute, 1,
                100_000);
        maxExpiryDays = maxExpiryDays == null ? 365 : Math.clamp(maxExpiryDays, 1, 365);
        defaultExpiryDays = defaultExpiryDays == null ? Math.min(30, maxExpiryDays)
                : Math.clamp(defaultExpiryDays, 1, maxExpiryDays);
    }

    public static EmbedProperties defaults() {
        return new EmbedProperties(null, null, null, null, null);
    }
}
