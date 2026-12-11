package com.easybi.ingest;

import com.easybi.common.ApiException;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.Map;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * HTTP for API connectors: never follows redirects by itself (each hop is checked by the {@link SsrfGuard}), caps
 * the response size, and never logs URLs with their query (which may carry an API key) or headers.
 */
@Component
public class RestClient {

    private static final Set<Integer> REDIRECTS = Set.of(301, 302, 303, 307, 308);

    private final HttpClient http;
    private final SsrfGuard guard;
    private final long maxBytes;
    private final int maxRedirects;

    public RestClient(SsrfGuard guard, IngestProperties properties) {
        this.guard = guard;
        this.maxBytes = properties.api().maxResponseMb() * 1024L * 1024L;
        this.maxRedirects = properties.api().maxRedirects();
        this.http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(Duration.ofSeconds(10)).build();
    }

    public record Response(int status, URI uri, Map<String, java.util.List<String>> headers, byte[] body) {
        public String header(String name) {
            return headers.entrySet().stream().filter(e -> e.getKey().equalsIgnoreCase(name))
                    .flatMap(e -> e.getValue().stream()).findFirst().orElse(null);
        }
    }

    public Response send(String method, URI uri, Map<String, String> headers, String body, Duration timeout) {
        URI current = uri;
        String currentMethod = method;
        String currentBody = body;
        Map<String, String> currentHeaders = headers;
        for (int hop = 0; ; hop++) {
            guard.check(current);
            HttpRequest.Builder request = HttpRequest.newBuilder(current).timeout(timeout);
            try {
                currentHeaders.forEach(request::header);
            } catch (IllegalArgumentException e) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "A request header is not allowed: " + e.getMessage());
            }
            request.method(currentMethod, currentBody == null ? HttpRequest.BodyPublishers.noBody()
                    : HttpRequest.BodyPublishers.ofString(currentBody));
            HttpResponse<InputStream> response;
            try {
                response = http.send(request.build(), HttpResponse.BodyHandlers.ofInputStream());
            } catch (HttpTimeoutException e) {
                throw new ApiException(HttpStatus.GATEWAY_TIMEOUT, "The API did not answer in time");
            } catch (IOException e) {
                throw new ApiException(HttpStatus.BAD_GATEWAY, "The API could not be reached: "
                        + e.getClass().getSimpleName());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "Interrupted");
            }
            if (REDIRECTS.contains(response.statusCode())) {
                close(response);
                String location = response.headers().firstValue("Location").orElse(null);
                if (location == null || hop >= maxRedirects) {
                    throw new ApiException(HttpStatus.BAD_GATEWAY, "The API redirected too often or without a target");
                }
                URI target = current.resolve(location);
                if (!sameOrigin(current, target)) {
                    // Credentials and custom headers are never sent to another host.
                    currentHeaders = Map.of("Accept", "application/json", "User-Agent", "EasyBi");
                }
                current = target;
                if (response.statusCode() == 303) {
                    currentMethod = "GET";
                    currentBody = null;
                }
                continue;
            }
            return new Response(response.statusCode(), current, response.headers().map(), read(response));
        }
    }

    static boolean sameOrigin(URI a, URI b) {
        return a.getScheme() != null && a.getScheme().equalsIgnoreCase(b.getScheme())
                && a.getHost() != null && a.getHost().equalsIgnoreCase(b.getHost()) && a.getPort() == b.getPort();
    }

    private byte[] read(HttpResponse<InputStream> response) {
        try (InputStream in = response.body()) {
            byte[] bytes = in.readNBytes((int) Math.min(Integer.MAX_VALUE - 8, maxBytes + 1));
            if (bytes.length > maxBytes) {
                throw new ApiException(HttpStatus.BAD_GATEWAY, "The API answer is larger than "
                        + (maxBytes / (1024 * 1024)) + " MB (easybi.connectors.api.max-response-mb)");
            }
            return bytes;
        } catch (IOException e) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "The API answer could not be read");
        }
    }

    private static void close(HttpResponse<InputStream> response) {
        try {
            response.body().close();
        } catch (IOException ignored) {
            // nothing to do
        }
    }
}
