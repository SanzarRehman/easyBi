package com.easybi.ai.provider;

/** The Chat Completions request parameter that limits the answer length (OpenAI-style providers only). */
public enum TokenLimitParam {
    MAX_TOKENS("max_tokens"),
    MAX_COMPLETION_TOKENS("max_completion_tokens"),
    /** Send no limit at all (the server's default applies). */
    NONE(null);

    private final String parameter;

    TokenLimitParam(String parameter) {
        this.parameter = parameter;
    }

    /** The JSON property name, or null for NONE. */
    public String parameter() {
        return parameter;
    }
}
