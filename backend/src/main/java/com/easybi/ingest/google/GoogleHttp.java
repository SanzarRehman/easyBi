package com.easybi.ingest.google;

import com.easybi.common.ApiException;
import com.easybi.ingest.IngestProperties;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * HTTP to Google only: every request goes to one of the {@link GoogleEndpoints} hosts. Redirects are followed by hand
 * and only to those hosts or to Google's file host ({@code *.googleusercontent.com}, where the Sheets CSV export
 * redirects), over https, without the Authorization header when the host changes. Answers are capped at
 * {@code easybi.connectors.api.max-response-mb}. URLs and headers are never logged.
 */
@Component
public class GoogleHttp {

    private static final Set<Integer> REDIRECTS = Set.of(301, 302, 303, 307, 308);
    static final String FILE_HOST_SUFFIX = ".googleusercontent.com";
    private static final int MAX_REDIRECTS = 5;

    private final HttpClient http;
    private final long maxBytes;
    private final GoogleEndpoints endpoints;

    @Autowired
    public GoogleHttp(IngestProperties properties) {
        this(properties, GoogleEndpoints.GOOGLE);
    }

    public GoogleHttp(IngestProperties properties, GoogleEndpoints endpoints) {
        this.maxBytes = properties.api().maxResponseMb() * 1024L * 1024L;
        this.endpoints = endpoints;
        this.http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(Duration.ofSeconds(10)).build();
    }

    public GoogleEndpoints endpoints() {
        return endpoints;
    }

    public record Response(int status, byte[] body, String contentType) {
        public String text() {
            return new String(body, StandardCharsets.UTF_8);
        }
    }

    public Response get(URI uri, Map<String, String> headers, Duration timeout) {
        return send("GET", uri, headers, null, timeout);
    }

    public Response post(URI uri, Map<String, String> headers, String body, Duration timeout) {
        return send("POST", uri, headers, body, timeout);
    }

    private Response send(String method, URI uri, Map<String, String> headers, String body, Duration timeout) {
        if (!endpointHost(uri)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Only Google's own hosts can be read");
        }
        URI current = uri;
        Map<String, String> currentHeaders = headers;
        for (int hop = 0; ; hop++) {
            HttpRequest.Builder request = HttpRequest.newBuilder(current).timeout(timeout);
            currentHeaders.forEach(request::header);
            request.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                    : HttpRequest.BodyPublishers.ofString(body));
            HttpResponse<InputStream> response;
            try {
                response = http.send(request.build(), HttpResponse.BodyHandlers.ofInputStream());
            } catch (HttpTimeoutException e) {
                throw new ApiException(HttpStatus.GATEWAY_TIMEOUT, "Google did not answer in time");
            } catch (IOException e) {
                throw new ApiException(HttpStatus.BAD_GATEWAY, "Google could not be reached: "
                        + e.getClass().getSimpleName());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "Interrupted");
            }
            if (REDIRECTS.contains(response.statusCode()) && "GET".equals(method)) {
                close(response);
                String location = response.headers().firstValue("Location").orElse(null);
                if (location == null || hop >= MAX_REDIRECTS) {
                    throw new ApiException(HttpStatus.BAD_GATEWAY, "Google redirected too often or without a target");
                }
                URI target = current.resolve(location);
                if (!redirectAllowed(target)) {
                    throw new ApiException(HttpStatus.BAD_GATEWAY, "Google redirected to a host EasyBI does not "
                            + "read from");
                }
                if (!target.getHost().equalsIgnoreCase(current.getHost())) {
                    currentHeaders = Map.of();
                }
                current = target;
                continue;
            }
            return new Response(response.statusCode(), read(response),
                    response.headers().firstValue("Content-Type").orElse(""));
        }
    }

    /** One of the endpoints, with the endpoint's scheme and port. */
    boolean endpointHost(URI uri) {
        for (URI e : new URI[] {endpoints.docs(), endpoints.sheets(), endpoints.bigquery(), endpoints.token()}) {
            if (e.getScheme().equalsIgnoreCase(uri.getScheme()) && e.getHost().equalsIgnoreCase(uri.getHost())
                    && e.getPort() == uri.getPort() && uri.getRawUserInfo() == null) {
                return true;
            }
        }
        return false;
    }

    /** A redirect target: an endpoint, or https on Google's file host. */
    boolean redirectAllowed(URI target) {
        if (target.getHost() == null || target.getRawUserInfo() != null) {
            return false;
        }
        String host = target.getHost().toLowerCase(Locale.ROOT);
        return endpointHost(target) || ("https".equalsIgnoreCase(target.getScheme())
                && host.endsWith(FILE_HOST_SUFFIX) && target.getPort() == -1);
    }

    private byte[] read(HttpResponse<InputStream> response) {
        try (InputStream in = response.body()) {
            byte[] bytes = in.readNBytes((int) Math.min(Integer.MAX_VALUE - 8, maxBytes + 1));
            if (bytes.length > maxBytes) {
                throw new ApiException(HttpStatus.BAD_GATEWAY, "Google's answer is larger than "
                        + (maxBytes / (1024 * 1024)) + " MB (easybi.connectors.api.max-response-mb)");
            }
            return bytes;
        } catch (IOException e) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "Google's answer could not be read");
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
