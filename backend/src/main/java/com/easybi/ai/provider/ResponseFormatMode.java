package com.easybi.ai.provider;

/**
 * How strictly the provider is asked for JSON. Answers are always parsed defensively anyway (code fences and text
 * around the object are tolerated), so NONE works with servers that support neither mode.
 */
public enum ResponseFormatMode {
    /** Ask for nothing special; the prompt alone asks for JSON. */
    NONE,
    /** Any JSON object (OpenAI {@code response_format: {type: json_object}}; Gemini {@code mime_type}). */
    JSON_OBJECT,
    /** JSON constrained by the feature's schema (OpenAI {@code json_schema}; Gemini {@code response_format.schema}). */
    JSON_SCHEMA
}
