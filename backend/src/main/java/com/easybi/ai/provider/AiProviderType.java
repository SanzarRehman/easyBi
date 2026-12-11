package com.easybi.ai.provider;

/**
 * Which AI service EasyBi talks to, with that service's defaults. {@code base-url} always overrides the default.
 *
 * <ul>
 *   <li>OPENAI: the OpenAI Chat Completions API; key required. Current OpenAI models take
 *       {@code max_completion_tokens} ({@code max_tokens} is deprecated and rejected by reasoning models) and
 *       reasoning models reject a non-default {@code temperature}, so none is sent by default.</li>
 *   <li>GEMINI: Google's native Gemini Interactions API ({@code POST /{version}/interactions}); key required; JSON
 *       output constrained by a schema.</li>
 *   <li>OPENAI_COMPATIBLE: any self-hosted or hosted server that speaks the Chat Completions protocol (vLLM,
 *       Ollama, LM Studio, LocalAI, ...); base URL required, key optional.</li>
 * </ul>
 */
public enum AiProviderType {

    OPENAI("https://api.openai.com/v1", true, TokenLimitParam.MAX_COMPLETION_TOKENS, null,
            ResponseFormatMode.JSON_OBJECT),
    GEMINI("https://generativelanguage.googleapis.com", true, TokenLimitParam.MAX_TOKENS, null,
            ResponseFormatMode.JSON_SCHEMA),
    OPENAI_COMPATIBLE(null, false, TokenLimitParam.MAX_TOKENS, 0.2, ResponseFormatMode.JSON_OBJECT);

    private final String defaultBaseUrl;
    private final boolean keyRequired;
    private final TokenLimitParam defaultTokenLimitParam;
    private final Double defaultTemperature;
    private final ResponseFormatMode defaultResponseFormat;

    AiProviderType(String defaultBaseUrl, boolean keyRequired, TokenLimitParam defaultTokenLimitParam,
                   Double defaultTemperature, ResponseFormatMode defaultResponseFormat) {
        this.defaultBaseUrl = defaultBaseUrl;
        this.keyRequired = keyRequired;
        this.defaultTokenLimitParam = defaultTokenLimitParam;
        this.defaultTemperature = defaultTemperature;
        this.defaultResponseFormat = defaultResponseFormat;
    }

    public String defaultBaseUrl() {
        return defaultBaseUrl;
    }

    public boolean keyRequired() {
        return keyRequired;
    }

    public TokenLimitParam defaultTokenLimitParam() {
        return defaultTokenLimitParam;
    }

    /** Null: send no temperature (the model's own default). */
    public Double defaultTemperature() {
        return defaultTemperature;
    }

    public ResponseFormatMode defaultResponseFormat() {
        return defaultResponseFormat;
    }
}
