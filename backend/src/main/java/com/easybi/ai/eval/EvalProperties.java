package com.easybi.ai.eval;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * The Ask accuracy eval harness ({@code easybi.ai.eval.*}).
 *
 * @param goldSetDir          extra folder of gold set files ({@code *.json}) besides the built-in ones; blank: none
 * @param questionDelayMillis pause between questions of a run (provider rate limits)
 * @param cli                 run one eval at startup and exit (for CI or a terminal); off unless a gold set is named
 */
@ConfigurationProperties("easybi.ai.eval")
public record EvalProperties(String goldSetDir, Long questionDelayMillis, Cli cli) {

    public EvalProperties {
        goldSetDir = goldSetDir == null || goldSetDir.isBlank() ? null : goldSetDir.trim();
        questionDelayMillis = questionDelayMillis == null || questionDelayMillis < 0 ? 0L : questionDelayMillis;
        cli = cli == null ? new Cli(null, null, null, null, null, null, null) : cli;
    }

    /**
     * @param goldSet            gold set id to run (blank: no command-line run)
     * @param username           the EasyBi user the questions are asked as (needs PLATFORM_ADMIN or DATA_ADMIN)
     * @param workspaceId        the workspace to ask in
     * @param output             file the run (metrics and per-question results) is written to as JSON
     * @param minDefinitionScore exit with status 1 when the mean definition score is lower (0-1; blank: no check)
     * @param k                  retrieval depth for table recall
     * @param execute            also run the drafted queries (default true)
     */
    public record Cli(String goldSet, String username, Long workspaceId, String output, Double minDefinitionScore,
                      Integer k, Boolean execute) {
        public Cli {
            goldSet = goldSet == null || goldSet.isBlank() ? null : goldSet.trim();
            output = output == null || output.isBlank() ? null : output.trim();
        }
    }
}
