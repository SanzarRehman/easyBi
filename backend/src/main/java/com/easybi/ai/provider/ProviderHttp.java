package com.easybi.ai.provider;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.http.HttpClient;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * JSON over HTTP to a model service, with the timeouts from the settings and every failure mapped to an
 * {@link AiException}. Provider error bodies are logged shortened and with the key blanked, never returned.
 */
final class ProviderHttp {

    private static final Logger log = LoggerFactory.getLogger(ProviderHttp.class);
    private static final int LOGGED_BODY = 300;

    private final RestClient rest;
    private final JsonMapper json;
    private final String apiKey;

    ProviderHttp(AiSettings settings, JsonMapper json) {
        Duration timeout = settings.timeout();
        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(timeout.compareTo(Duration.ofSeconds(10)) < 0 ? timeout : Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(client);
        factory.setReadTimeout(timeout);
        this.rest = RestClient.builder().requestFactory(factory).build();
        this.json = json;
        this.apiKey = settings.apiKey();
    }

    JsonNode post(String url, Map<String, String> headers, Map<String, Object> body) {
        String payload = json.writeValueAsString(body);
        try {
            return rest.post().uri(url)
                    .headers(h -> headers.forEach(h::set))
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.APPLICATION_JSON)
                    .body(payload)
                    .exchange((request, response) -> {
                        int status = response.getStatusCode().value();
                        String text = new String(response.getBody().readAllBytes(), StandardCharsets.UTF_8);
                        if (status >= 400) {
                            log.warn("AI provider answered HTTP {}: {}", status, sanitize(text));
                            throw forStatus(status).withProviderStatus(status);
                        }
                        try {
                            return json.readTree(withoutStreamEnd(text));
                        } catch (JacksonException e) {
                            log.warn("AI provider answered with non-JSON content: {}", sanitize(text));
                            throw AiException.providerFailed();
                        }
                    });
        } catch (ResourceAccessException e) {
            AiException mapped = forIoFailure(e);
            log.warn("AI provider call failed ({}): {}", mapped.reason(), sanitize(String.valueOf(e.getMessage())));
            throw mapped;
        }
    }

    /**
     * Some OpenAI-compatible routers end even a non-streamed answer with the stream terminator
     * ({@code data: [DONE]}) after the JSON body; that line is dropped so the body still reads as JSON.
     */
    static String withoutStreamEnd(String text) {
        return STREAM_END.matcher(text).replaceFirst("");
    }

    private static final java.util.regex.Pattern STREAM_END =
            java.util.regex.Pattern.compile("\\s*data:\\s*\\[DONE\\]\\s*\\z");

    static AiException forStatus(int status) {
        if (status == 401 || status == 403) {
            return AiException.credentials();
        }
        if (status == 429) {
            return AiException.providerRateLimited();
        }
        if (status == 408 || status == 504) {
            return AiException.timeout();
        }
        if (status >= 500) {
            return AiException.providerFailed();
        }
        return AiException.requestRejected();
    }

    static AiException forIoFailure(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof HttpTimeoutException || t instanceof SocketTimeoutException
                    || t instanceof InterruptedIOException) {
                return AiException.timeout();
            }
            if (t instanceof ConnectException) {
                return AiException.unreachable();
            }
            if (t.getCause() == t) {
                break;
            }
        }
        return e instanceof IOException || e.getCause() instanceof IOException ? AiException.unreachable()
                : AiException.providerFailed();
    }

    /** Shortened, single-line, with the key removed: safe for the server log. */
    String sanitize(String text) {
        String s = text == null ? "" : text.replaceAll("[\\r\\n\\t]+", " ");
        if (apiKey != null && !apiKey.isEmpty()) {
            s = s.replace(apiKey, "***");
        }
        return s.length() > LOGGED_BODY ? s.substring(0, LOGGED_BODY) + "…" : s;
    }
}
