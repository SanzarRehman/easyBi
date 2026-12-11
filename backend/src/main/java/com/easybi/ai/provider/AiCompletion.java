package com.easybi.ai.provider;

import tools.jackson.databind.JsonNode;

/**
 * The model's answer. {@code json} is the first JSON object found in {@code text} (null when there is none);
 * {@code finishReason} is the provider's own value ("stop", "length", "completed", "incomplete", ...).
 */
public record AiCompletion(String text, JsonNode json, Usage usage, String finishReason, String model) {

    /** Token counts as reported by the provider; any of them may be null. */
    public record Usage(Integer inputTokens, Integer outputTokens, Integer totalTokens) {
        public static final Usage UNKNOWN = new Usage(null, null, null);
    }

    public AiCompletion withJson(JsonNode parsed) {
        return new AiCompletion(text, parsed, usage, finishReason, model);
    }
}
