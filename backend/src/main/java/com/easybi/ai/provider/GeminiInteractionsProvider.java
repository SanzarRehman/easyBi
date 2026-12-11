package com.easybi.ai.provider;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Google Gemini through its native Interactions API ({@code POST {baseUrl}/{version}/interactions}, key in the
 * {@code x-goog-api-key} header, optional {@code Api-Revision} header).
 *
 * <p>Request body: {@code model}, {@code input} (text), {@code system_instruction} (text),
 * {@code generation_config} ({@code max_output_tokens}, {@code temperature} unless omitted, {@code thinking_level}
 * when configured), {@code response_format} ({@code {type: "text", mime_type: "application/json", schema}}) and
 * {@code store: false} so prompts (which can hold catalog text and result values) are not kept by the service.
 *
 * <p>Response: {@code status} ({@code completed}, {@code incomplete}, {@code failed}, ...), {@code steps[]} whose
 * {@code type} is {@code model_output} carry {@code content[]} items of {@code type: "text"}, and {@code usage}
 * ({@code total_input_tokens}, {@code total_output_tokens}, {@code total_tokens}). A {@code failed} interaction
 * carries {@code errors[]} of {@code {code, message}}: safety or block codes are reported as "declined" (422), other
 * codes as a provider failure naming the code (502); the message is only logged. A cancelled, empty, or failed
 * interaction without errors is reported as "declined". The provider's text never reaches the caller.
 *
 * <p>A conversation with correction rounds is sent as one text input that quotes the earlier answer and the
 * error, which every model handles and keeps the request stateless.
 */
public class GeminiInteractionsProvider implements AiProvider {

    private static final Logger log = LoggerFactory.getLogger(GeminiInteractionsProvider.class);
    private static final Set<String> USABLE = Set.of("completed", "incomplete");
    /** Error codes of a failed interaction that mean the answer was blocked rather than broken. */
    private static final Pattern BLOCKED = Pattern.compile(
            "(?i).*(safety|block|prohibit|recitation|spii|harm).*");
    private static final Pattern UNSAFE_CODE_CHARS = Pattern.compile("[^A-Za-z0-9_.-]");
    static final int MAX_CODE = 64;

    private final AiSettings settings;
    private final ProviderHttp http;
    /** Until a call succeeds, a 404 on {@code v1} may mean the API is only served on another version. */
    private final AtomicBoolean versionHintDue = new AtomicBoolean(true);

    private final String embeddingApiVersion;

    public GeminiInteractionsProvider(AiSettings settings, JsonMapper json) {
        this(settings, json, null);
    }

    /** @param embeddingApiVersion path version of the embeddings API (blank: {@code v1beta}, where Google serves it) */
    public GeminiInteractionsProvider(AiSettings settings, JsonMapper json, String embeddingApiVersion) {
        this.settings = settings;
        this.http = new ProviderHttp(settings, json);
        this.embeddingApiVersion = embeddingApiVersion == null || embeddingApiVersion.isBlank() ? "v1beta"
                : embeddingApiVersion.trim();
    }

    @Override
    public boolean supportsEmbeddings() {
        return settings.embeddingModel() != null;
    }

    /**
     * Gemini embeddings ({@code POST {baseUrl}/{version}/models/{model}:batchEmbedContents}, a separate API from
     * Interactions): one request item per text, {@code {model: "models/<m>", content: {parts: [{text}]}}}, plus
     * {@code outputDimensionality} when configured. {@code gemini-embedding-001} (and the older text-embedding
     * models) take {@code taskType} RETRIEVAL_DOCUMENT or RETRIEVAL_QUERY; newer models take no task type but the
     * documented text prefixes ({@code "task: search result | query: "} for questions,
     * {@code "title: none | text: "} for documents). Vectors come from {@code embeddings[].values}.
     */
    @Override
    public List<float[]> embed(List<String> texts, EmbeddingTask task, Integer dimensions) {
        if (!supportsEmbeddings()) {
            return AiProvider.super.embed(texts, task, dimensions);
        }
        JsonNode response = http.post(embeddingUrl(), headers(), embeddingBody(texts, task, dimensions));
        float[][] ordered = new float[texts.size()][];
        int i = 0;
        for (JsonNode item : response.path("embeddings")) {
            if (i >= ordered.length) {
                throw AiException.providerFailed();
            }
            ordered[i++] = OpenAiCompatibleProvider.vector(item.path("values"));
        }
        return OpenAiCompatibleProvider.complete(ordered, texts.size(), i);
    }

    String embeddingUrl() {
        return settings.baseUrl() + "/" + embeddingApiVersion + "/models/" + bareModel() + ":batchEmbedContents";
    }

    private String bareModel() {
        String model = settings.embeddingModel();
        return model.startsWith("models/") ? model.substring("models/".length()) : model;
    }

    /** Whether the model takes a {@code taskType} (older models) instead of text prefixes (gemini-embedding-2+). */
    boolean usesTaskType() {
        String model = bareModel();
        return model.contains("embedding-001") || model.startsWith("text-embedding") || model.startsWith("embedding-");
    }

    Map<String, Object> embeddingBody(List<String> texts, EmbeddingTask task, Integer dimensions) {
        boolean taskType = usesTaskType();
        List<Map<String, Object>> requests = new java.util.ArrayList<>();
        for (String text : texts) {
            Map<String, Object> request = new LinkedHashMap<>();
            request.put("model", "models/" + bareModel());
            String content = taskType ? text : task == EmbeddingTask.QUERY ? "task: search result | query: " + text
                    : "title: none | text: " + text;
            request.put("content", Map.of("parts", List.of(Map.of("text", content))));
            if (taskType) {
                request.put("taskType", task == EmbeddingTask.QUERY ? "RETRIEVAL_QUERY" : "RETRIEVAL_DOCUMENT");
            }
            if (dimensions != null) {
                request.put("outputDimensionality", dimensions);
            }
            requests.add(request);
        }
        return Map.of("requests", requests);
    }

    @Override
    public AiCompletion complete(AiPrompt prompt) {
        JsonNode response = post(prompt);
        String status = OpenAiCompatibleProvider.text(response.path("status"));
        if ("failed".equals(status) && response.path("errors").isArray() && !response.path("errors").isEmpty()) {
            throw failure(response.path("errors"));
        }
        StringBuilder text = new StringBuilder();
        for (JsonNode step : response.path("steps")) {
            if (!"model_output".equals(OpenAiCompatibleProvider.text(step.path("type")))) {
                continue;
            }
            for (JsonNode content : step.path("content")) {
                if ("text".equals(OpenAiCompatibleProvider.text(content.path("type")))) {
                    text.append(OpenAiCompatibleProvider.text(content.path("text")));
                }
            }
        }
        if (!USABLE.contains(status) || text.isEmpty()) {
            throw AiException.declined();
        }
        JsonNode usage = response.path("usage");
        return new AiCompletion(text.toString(), null, new AiCompletion.Usage(
                OpenAiCompatibleProvider.integer(usage.path("total_input_tokens")),
                OpenAiCompatibleProvider.integer(usage.path("total_output_tokens")),
                OpenAiCompatibleProvider.integer(usage.path("total_tokens"))), status,
                response.path("model").isString() ? response.path("model").asString() : settings.model());
    }

    /**
     * Sends the request. A 404 before any call has succeeded, on API version {@code v1}, logs one hint to try
     * {@code v1beta}: Google documents the Interactions API on {@code v1}, but its REST examples use
     * {@code v1beta}. The version is never switched silently.
     */
    private JsonNode post(AiPrompt prompt) {
        try {
            JsonNode response = http.post(url(), headers(), body(prompt));
            versionHintDue.set(false);
            return response;
        } catch (AiException e) {
            if (e.providerStatus() == 404 && "v1".equals(settings.geminiApiVersion())
                    && versionHintDue.compareAndSet(true, false)) {
                log.warn("Gemini answered 404 Not Found for {}; if the Interactions API is not served on v1 for "
                        + "your key or model, set EASYBI_AI_GEMINI_API_VERSION=v1beta", url());
            }
            throw e;
        }
    }

    /**
     * A failed interaction with {@code errors[]}: blocked-looking codes mean the provider declined; anything else is
     * a provider failure naming the (sanitised) first code. Error messages are only logged, shortened.
     */
    private AiException failure(JsonNode errors) {
        String firstCode = null;
        boolean blocked = false;
        StringBuilder logged = new StringBuilder();
        for (JsonNode error : errors) {
            String code = code(error.path("code"));
            firstCode = firstCode == null ? code : firstCode;
            blocked |= BLOCKED.matcher(code).matches();
            logged.append(code).append(": ").append(OpenAiCompatibleProvider.text(error.path("message"))).append("; ");
        }
        log.warn("Gemini interaction failed: {}", http.sanitize(logged.toString()));
        return blocked ? AiException.declined() : AiException.providerFailed(firstCode);
    }

    /** The error code reduced to a short token that is safe to show: letters, digits, {@code _ . -}. */
    static String code(JsonNode node) {
        String raw = node.isString() ? node.asString() : node.isNumber() ? node.asString() : "";
        String safe = UNSAFE_CODE_CHARS.matcher(raw).replaceAll("");
        if (safe.isEmpty()) {
            return "UNKNOWN";
        }
        return safe.length() > MAX_CODE ? safe.substring(0, MAX_CODE) : safe;
    }

    String url() {
        return settings.baseUrl() + "/" + settings.geminiApiVersion() + "/interactions";
    }

    Map<String, String> headers() {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("x-goog-api-key", settings.apiKey());
        if (settings.geminiApiRevision() != null) {
            headers.put("Api-Revision", settings.geminiApiRevision());
        }
        return headers;
    }

    Map<String, Object> body(AiPrompt prompt) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", settings.model());
        body.put("input", input(prompt));
        if (prompt.system() != null && !prompt.system().isBlank()) {
            body.put("system_instruction", prompt.system());
        }
        Map<String, Object> generation = new LinkedHashMap<>();
        generation.put("max_output_tokens", settings.maxOutputTokens());
        if (settings.temperature() != null) {
            generation.put("temperature", settings.temperature());
        }
        if (settings.geminiThinkingLevel() != null) {
            generation.put("thinking_level", settings.geminiThinkingLevel());
        }
        body.put("generation_config", generation);
        if (settings.responseFormat() != ResponseFormatMode.NONE) {
            Map<String, Object> format = new LinkedHashMap<>();
            format.put("type", "text");
            format.put("mime_type", "application/json");
            if (settings.responseFormat() == ResponseFormatMode.JSON_SCHEMA && prompt.schema() != null) {
                format.put("schema", prompt.schema());
            }
            body.put("response_format", format);
        }
        body.put("store", false);
        return body;
    }

    /** A single question goes as is; a correction round quotes the earlier turns. */
    static String input(AiPrompt prompt) {
        if (prompt.messages().size() == 1) {
            return prompt.messages().getFirst().text();
        }
        StringBuilder input = new StringBuilder();
        for (AiPrompt.AiMessage m : prompt.messages()) {
            input.append(m.role() == AiPrompt.AiMessage.Role.USER ? "### User\n" : "### Your previous answer\n")
                    .append(m.text()).append("\n\n");
        }
        input.append("### Task\nAnswer the last user message.");
        return input.toString();
    }
}
