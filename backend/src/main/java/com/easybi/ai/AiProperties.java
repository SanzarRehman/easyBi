package com.easybi.ai;

import com.easybi.ai.provider.AiProviderType;
import com.easybi.ai.provider.ResponseFormatMode;
import com.easybi.ai.provider.TokenLimitParam;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * AI assistant configuration ({@code easybi.ai.*}). Everything is optional except when {@code enabled}; then the
 * provider's required settings are checked at startup (see {@link AiSettings}). Blank values mean "use the
 * provider's default". The API key is never logged, returned or written to the audit trail.
 *
 * @param temperature       a number, blank for the provider default, or {@code omit} to never send one
 * @param tokenLimitParam   OpenAI-style providers: which request parameter carries the output token limit
 * @param responseFormat    NONE, JSON_OBJECT or JSON_SCHEMA (schema-constrained) output
 * @param rateLimitPerMinute AI requests one user may make per minute (interactive endpoints)
 */
@ConfigurationProperties("easybi.ai")
public record AiProperties(boolean enabled, AiProviderType provider, String baseUrl, String apiKey, String model,
                           String embeddingModel, Integer timeoutSeconds, Integer maxOutputTokens,
                           String temperature, TokenLimitParam tokenLimitParam, ResponseFormatMode responseFormat,
                           Integer rateLimitPerMinute, Gemini gemini, Descriptions descriptions, Ask ask,
                           Explain explain) {

    public AiProperties {
        provider = provider == null ? AiProviderType.OPENAI_COMPATIBLE : provider;
        baseUrl = blankToNull(baseUrl);
        apiKey = blankToNull(apiKey);
        model = blankToNull(model);
        embeddingModel = blankToNull(embeddingModel);
        temperature = blankToNull(temperature);
        gemini = gemini == null ? new Gemini(null, null, null) : gemini;
        descriptions = descriptions == null ? new Descriptions(false, null, null) : descriptions;
        ask = ask == null ? new Ask(null, null, null, null, null, null) : ask;
        explain = explain == null ? new Explain(null, null, null) : explain;
    }

    /**
     * Gemini Interactions API settings.
     *
     * @param apiVersion    path version, {@code v1} (stable, default) or {@code v1beta}
     * @param apiRevision   value of the {@code Api-Revision} header; blank sends none
     * @param thinkingLevel {@code generation_config.thinking_level} (minimal, low, medium, high, xhigh); blank omits
     */
    public record Gemini(String apiVersion, String apiRevision, String thinkingLevel) {
        public Gemini {
            apiVersion = blankToNull(apiVersion) == null ? "v1" : apiVersion.trim();
            apiRevision = blankToNull(apiRevision);
            thinkingLevel = blankToNull(thinkingLevel);
        }
    }

    /**
     * @param includeSampleValues add a few values of visible, unmasked columns, and profiled values (min, max, top
     *                            values) of tables without row policies, to description prompts
     * @param jobConcurrency      tables a background description job describes at the same time (1 to 8,
     *                            default 2)
     * @param refreshSearch       after a description job, re-embed what changed when an embedding model is set
     *                            (default true)
     */
    public record Descriptions(boolean includeSampleValues, Integer jobConcurrency, Boolean refreshSearch) {
        public Descriptions {
            jobConcurrency = jobConcurrency == null ? 2 : Math.clamp(jobConcurrency, 1, 8);
            refreshSearch = refreshSearch == null || refreshSearch;
        }
    }

    /**
     * @param maxCandidateTables   catalog tables sent to the model with their columns when proposing a dataset;
     *                             when search finds more, the model first picks from a compact list
     * @param maxColumnsPerTable   columns per candidate table
     * @param maxCandidateDatasets existing datasets offered to the model
     * @param repairRounds         times an invalid answer is sent back with the error for correction
     * @param selectionTables      tables in the compact list (name and one-line description) of the first step
     *                             (at most 80, the search pool)
     * @param maxChosenTables      tables the model may pick from that list
     */
    public record Ask(Integer maxCandidateTables, Integer maxColumnsPerTable, Integer maxCandidateDatasets,
                      Integer repairRounds, Integer selectionTables, Integer maxChosenTables) {
        public Ask {
            maxCandidateTables = positive(maxCandidateTables, 8);
            maxColumnsPerTable = positive(maxColumnsPerTable, 40);
            maxCandidateDatasets = positive(maxCandidateDatasets, 5);
            repairRounds = repairRounds == null || repairRounds < 0 ? 2 : Math.min(repairRounds, 5);
            selectionTables = Math.min(positive(selectionTables, 40), 80);
            maxChosenTables = positive(maxChosenTables, 8);
        }
    }

    /**
     * @param sendResultData send result rows to the model (false: only column metadata and the row count)
     * @param maxRows        result rows sent at most
     * @param maxCellLength  characters per text cell sent at most
     */
    public record Explain(Boolean sendResultData, Integer maxRows, Integer maxCellLength) {
        public Explain {
            sendResultData = sendResultData == null || sendResultData;
            maxRows = positive(maxRows, 200);
            maxCellLength = positive(maxCellLength, 200);
        }
    }

    /** Never prints the API key. */
    @Override
    public String toString() {
        return "AiProperties[enabled=" + enabled + ", provider=" + provider + ", model=" + model
                + ", apiKey=" + (apiKey == null ? "none" : "***") + "]";
    }

    static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static int positive(Integer value, int fallback) {
        return value == null || value < 1 ? fallback : value;
    }
}
