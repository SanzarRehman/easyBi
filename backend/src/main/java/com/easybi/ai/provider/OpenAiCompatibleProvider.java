package com.easybi.ai.provider;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * OpenAI Chat Completions ({@code POST {baseUrl}/chat/completions}), for OpenAI itself and every server that
 * speaks the same protocol. Request: {@code model}, {@code messages} (system first), the configured token-limit
 * parameter, {@code temperature} unless omitted, and {@code response_format} per the configured mode. Response:
 * {@code choices[0].message.content}, {@code choices[0].finish_reason}, {@code usage.prompt_tokens},
 * {@code usage.completion_tokens}, {@code usage.total_tokens}.
 */
public class OpenAiCompatibleProvider implements AiProvider {

    private final AiSettings settings;
    private final ProviderHttp http;

    public OpenAiCompatibleProvider(AiSettings settings, JsonMapper json) {
        this.settings = settings;
        this.http = new ProviderHttp(settings, json);
    }

    @Override
    public AiCompletion complete(AiPrompt prompt) {
        JsonNode response = http.post(settings.baseUrl() + "/chat/completions", headers(), body(prompt));
        JsonNode choice = response.path("choices").path(0);
        JsonNode message = choice.path("message");
        String finish = text(choice.path("finish_reason"));
        String content = text(message.path("content"));
        if ("content_filter".equals(finish) || !text(message.path("refusal")).isEmpty() || content.isBlank()) {
            throw AiException.declined();
        }
        JsonNode usage = response.path("usage");
        return new AiCompletion(content, null, new AiCompletion.Usage(integer(usage.path("prompt_tokens")),
                integer(usage.path("completion_tokens")), integer(usage.path("total_tokens"))), finish,
                response.path("model").isString() ? response.path("model").asString() : settings.model());
    }

    Map<String, Object> body(AiPrompt prompt) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", settings.model());
        List<Map<String, String>> messages = new ArrayList<>();
        if (prompt.system() != null && !prompt.system().isBlank()) {
            messages.add(Map.of("role", "system", "content", prompt.system()));
        }
        for (AiPrompt.AiMessage m : prompt.messages()) {
            messages.add(Map.of("role", m.role() == AiPrompt.AiMessage.Role.USER ? "user" : "assistant",
                    "content", m.text()));
        }
        body.put("messages", messages);
        if (settings.tokenLimitParam().parameter() != null) {
            body.put(settings.tokenLimitParam().parameter(), settings.maxOutputTokens());
        }
        if (settings.temperature() != null) {
            body.put("temperature", settings.temperature());
        }
        ResponseFormatMode mode = settings.responseFormat();
        if (mode == ResponseFormatMode.JSON_SCHEMA && prompt.schema() != null) {
            body.put("response_format", Map.of("type", "json_schema", "json_schema", Map.of(
                    "name", prompt.schemaName() == null ? "answer" : prompt.schemaName(),
                    "schema", prompt.schema(), "strict", false)));
        } else if (mode != ResponseFormatMode.NONE) {
            body.put("response_format", Map.of("type", "json_object"));
        }
        return body;
    }

    @Override
    public boolean supportsEmbeddings() {
        return settings.embeddingModel() != null;
    }

    /**
     * {@code POST {baseUrl}/embeddings} with {@code model}, {@code input} and, when configured, {@code dimensions}
     * (OpenAI text-embedding-3 models shorten their vectors; other servers may not support it). Vectors come from
     * {@code data[].embedding}, put in order by {@code data[].index} when present. The task makes no difference here.
     */
    @Override
    public List<float[]> embed(List<String> texts, EmbeddingTask task, Integer dimensions) {
        if (!supportsEmbeddings()) {
            return AiProvider.super.embed(texts, task, dimensions);
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", settings.embeddingModel());
        body.put("input", texts);
        if (dimensions != null) {
            body.put("dimensions", dimensions);
        }
        JsonNode response = http.post(settings.baseUrl() + "/embeddings", headers(), body);
        float[][] ordered = new float[texts.size()][];
        int position = 0;
        for (JsonNode item : response.path("data")) {
            int index = item.path("index").isNumber() ? item.path("index").asInt() : position;
            position++;
            if (index < 0 || index >= ordered.length) {
                throw AiException.providerFailed();
            }
            ordered[index] = vector(item.path("embedding"));
        }
        return complete(ordered, texts.size(), position);
    }

    /** The vectors when there is exactly one, non-empty, per text; a provider failure otherwise. */
    static List<float[]> complete(float[][] ordered, int expected, int received) {
        if (received != expected) {
            throw AiException.providerFailed();
        }
        for (float[] v : ordered) {
            if (v == null || v.length == 0) {
                throw AiException.providerFailed();
            }
        }
        return List.of(ordered);
    }

    /** The numbers of a JSON array as a vector; anything else is a provider failure. */
    static float[] vector(JsonNode values) {
        if (!values.isArray()) {
            throw AiException.providerFailed();
        }
        float[] vector = new float[values.size()];
        for (int i = 0; i < vector.length; i++) {
            if (!values.get(i).isNumber()) {
                throw AiException.providerFailed();
            }
            vector[i] = (float) values.get(i).asDouble();
        }
        return vector;
    }

    private Map<String, String> headers() {
        return settings.apiKey() == null ? Map.of() : Map.of("Authorization", "Bearer " + settings.apiKey());
    }

    static String text(JsonNode node) {
        return node != null && node.isString() ? node.asString() : "";
    }

    static Integer integer(JsonNode node) {
        return node != null && node.isNumber() ? node.asInt() : null;
    }
}
