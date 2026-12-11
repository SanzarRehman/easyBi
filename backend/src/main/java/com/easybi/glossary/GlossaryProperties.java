package com.easybi.glossary;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Business glossary settings ({@code easybi.glossary.*}).
 *
 * @param requireDifferentApprover when true, whoever submitted a term (or a revision) cannot approve it
 * @param ask                      how approved terms feed "Ask"
 */
@ConfigurationProperties("easybi.glossary")
public record GlossaryProperties(boolean requireDifferentApprover, Ask ask) {

    public GlossaryProperties {
        ask = ask == null ? new Ask(null, null, null) : ask;
    }

    /**
     * @param maxTerms            approved terms matched in a question that are used (boost and prompt), at most
     * @param maxDefinitionChars  characters of one definition sent to the model
     * @param maxContextChars     characters of the whole glossary block sent to the model (about 4 per token)
     */
    public record Ask(Integer maxTerms, Integer maxDefinitionChars, Integer maxContextChars) {
        public Ask {
            maxTerms = maxTerms == null ? 5 : Math.clamp(maxTerms, 0, 20);
            maxDefinitionChars = maxDefinitionChars == null ? 400 : Math.clamp(maxDefinitionChars, 50, 4000);
            maxContextChars = maxContextChars == null ? 2000 : Math.clamp(maxContextChars, 200, 20000);
        }
    }
}
