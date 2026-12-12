package com.easybi.knowledge;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Knowledge preparation limits ({@code easybi.knowledge.*}).
 *
 * @param joinCheckMaxChecks      value checks one join check runs to find new joins, at most (scoring suggested
 *                                joins is not counted)
 * @param joinCheckSampleValues   distinct values of the referencing column checked per join
 * @param joinCheckTimeoutSeconds timeout of each check statement
 */
@ConfigurationProperties("easybi.knowledge")
public record KnowledgeProperties(Integer joinCheckMaxChecks, Integer joinCheckSampleValues,
                                  Integer joinCheckTimeoutSeconds) {

    public KnowledgeProperties {
        joinCheckMaxChecks = clamp(joinCheckMaxChecks, 300, 0, 5_000);
        joinCheckSampleValues = clamp(joinCheckSampleValues, 1_000, 10, 100_000);
        joinCheckTimeoutSeconds = clamp(joinCheckTimeoutSeconds, 20, 1, 600);
    }

    private static int clamp(Integer value, int fallback, int min, int max) {
        return value == null ? fallback : Math.max(min, Math.min(max, value));
    }
}
