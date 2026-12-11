package com.easybi.ai.provider;

/**
 * What a text is embedded for. Providers that distinguish them get the matching task type or text prefix: catalog
 * objects are stored as {@code DOCUMENT}s, a question is embedded as a search {@code QUERY}.
 */
public enum EmbeddingTask { DOCUMENT, QUERY }
