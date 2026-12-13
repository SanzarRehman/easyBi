package com.easybi.ingest;

import com.easybi.common.ApiException;
import com.easybi.connection.ApiTester;
import com.easybi.connector.ConnectorFields;
import com.easybi.connector.TestResult;
import com.jayway.jsonpath.Configuration;
import com.jayway.jsonpath.InvalidPathException;
import com.jayway.jsonpath.JsonPath;
import com.jayway.jsonpath.Option;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reads records from a JSON API: builds each request from the connection (base URL, authentication, headers) and
 * the table's request settings (path, parameters, records path, pagination), follows pages, and flattens every
 * record into columns: nested objects become {@code a.b} (column {@code a_b}), arrays JSON text.
 */
@Component
public class ApiFetcher implements ApiTester, RemoteReader {

    static final int MAX_DEPTH = 5;
    private static final Pattern LINK_NEXT = Pattern.compile("<([^>]+)>\\s*;[^,]*rel=\"?next\"?",
            Pattern.CASE_INSENSITIVE);
    private static final Configuration JSON = Configuration.defaultConfiguration()
            .addOptions(Option.SUPPRESS_EXCEPTIONS);
    /** Objects keep their key order (LinkedHashMap), decimals stay exact (BigDecimal). */
    private static final JsonMapper MAPPER = JsonMapper.builder()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).build();

    private final RestClient http;
    private final IngestProperties properties;

    public ApiFetcher(RestClient http, IngestProperties properties) {
        this.http = http;
        this.properties = properties;
    }

    /** Connection settings, decrypted secrets and one table's request settings. */
    public record Call(Map<String, Object> connection, Map<String, String> secrets, Map<String, Object> request) {
    }

    /** Receives each page's flattened records; return false to stop. */
    public interface PageHandler {
        boolean page(List<Map<String, String>> records);
    }

    @Override
    public com.easybi.connector.ImportConnector.SourceKind kind() {
        return com.easybi.connector.ImportConnector.SourceKind.REST_API;
    }

    /** The request path (or "/"). */
    @Override
    public String sourceName(Call call) {
        String path = ConnectorFields.string(call.request(), "path");
        return path == null || path.isBlank() ? "/" : ConnectorFields.shorten(path);
    }

    /** Fetches pages until the pagination ends, {@code maxPages} is reached or the handler stops. Returns pages. */
    @Override
    public int fetch(Call call, int maxPages, PageHandler handler) {
        Map<String, Object> r = call.request();
        String pagination = value(r, "pagination", "NONE");
        int limit = (int) Math.min(Math.min(maxPages,
                ConnectorFields.number(call.connection(), "maxPages", 100)), properties.api().maxPages());
        long pageSize = ConnectorFields.number(r, "pageSize", 100);
        long page = ConnectorFields.number(r, "startPage", 1);
        long offset = 0;
        String cursor = null;
        URI next = null;
        int pages = 0;
        while (pages < limit) {
            Map<String, String> params = new LinkedHashMap<>(ConnectorFields.stringMap(r, "queryParams"));
            switch (pagination) {
                case "PAGE_NUMBER" -> {
                    params.put(value(r, "pageParam", "page"), Long.toString(page));
                    if (ConnectorFields.string(r, "pageSizeParam") != null) {
                        params.put(ConnectorFields.string(r, "pageSizeParam"), Long.toString(pageSize));
                    }
                }
                case "OFFSET_LIMIT" -> {
                    params.put(value(r, "offsetParam", "offset"), Long.toString(offset));
                    params.put(value(r, "limitParam", "limit"), Long.toString(pageSize));
                }
                case "CURSOR" -> {
                    if (cursor != null) {
                        params.put(value(r, "cursorParam", "cursor"), cursor);
                    }
                }
                default -> {
                }
            }
            URI uri = next != null ? withQueryKey(call, next) : uri(call, params);
            RestClient.Response response = send(call, uri);
            pages++;
            Object document = parse(response.body());
            List<Map<String, String>> records = records(document, value(r, "recordsPath", "$"));
            if (!handler.page(records)) {
                break;
            }
            boolean more = switch (pagination) {
                case "PAGE_NUMBER" -> !records.isEmpty()
                        && (ConnectorFields.string(r, "pageSizeParam") == null || records.size() >= pageSize);
                case "OFFSET_LIMIT" -> records.size() >= pageSize;
                case "CURSOR" -> {
                    cursor = cursor(document, ConnectorFields.string(r, "cursorPath"));
                    yield cursor != null && !records.isEmpty();
                }
                case "LINK_HEADER" -> {
                    next = linkNext(response);
                    if (next != null && !RestClient.sameOrigin(response.uri(), next)) {
                        throw new ApiException(HttpStatus.BAD_GATEWAY, "The API's next-page link points to "
                                + "another host; EasyBi does not send the credentials there");
                    }
                    yield next != null;
                }
                default -> false;
            };
            if (!more) {
                break;
            }
            page++;
            offset += records.size();
        }
        return pages;
    }

    private RestClient.Response send(Call call, URI uri) {
        Map<String, Object> r = call.request();
        String method = value(r, "method", "GET");
        String body = "POST".equals(method) ? ConnectorFields.string(r, "body") : null;
        if (body != null) {
            try {
                MAPPER.readTree(body);
            } catch (JacksonException e) {
                throw ConnectorFields.bad("The JSON body is not valid JSON");
            }
        }
        Map<String, String> headers = headers(call);
        if (body != null) {
            headers.put("Content-Type", "application/json");
        }
        RestClient.Response response = http.send(method, uri, headers, body,
                Duration.ofSeconds(ConnectorFields.number(call.connection(), "timeoutSeconds", 30)));
        if (response.status() == 401 || response.status() == 403) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "The API rejected the credentials (HTTP "
                    + response.status() + ")");
        }
        if (response.status() >= 400) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "The API answered HTTP " + response.status());
        }
        return response;
    }

    /** One GET of the base URL with the connection's authentication. */
    @Override
    public TestResult test(Map<String, Object> connection, Map<String, String> secrets) {
        Instant start = Instant.now();
        try {
            Call call = new Call(connection, secrets, Map.of());
            RestClient.Response response = http.send("GET", uri(call, Map.of()), headers(call), null,
                    Duration.ofSeconds(ConnectorFields.number(connection, "timeoutSeconds", 30)));
            long millis = Duration.between(start, Instant.now()).toMillis();
            int status = response.status();
            if (status == 401 || status == 403) {
                return new TestResult(false, millis, null, "The API rejected the credentials (HTTP " + status + ")");
            }
            if (status >= 500) {
                return new TestResult(false, millis, null, "The API answered HTTP " + status);
            }
            return new TestResult(true, millis, response.header("Server"), "Reached the API (HTTP " + status + ")");
        } catch (ApiException e) {
            return new TestResult(false, Duration.between(start, Instant.now()).toMillis(), null, e.getMessage());
        }
    }

    // ---- request building ----------------------------------------------------------------------------------------

    static URI uri(Call call, Map<String, String> params) {
        String base = ConnectorFields.string(call.connection(), "baseUrl");
        String path = ConnectorFields.string(call.request(), "path");
        StringBuilder url = new StringBuilder(base);
        if (path != null && !path.isBlank()) {
            if (path.contains("://") || path.startsWith("//")) {
                throw ConnectorFields.bad("The path must be relative to the base URL");
            }
            boolean slashBase = base.endsWith("/");
            boolean slashPath = path.startsWith("/");
            url.append(slashBase && slashPath ? path.substring(1) : !slashBase && !slashPath ? "/" + path : path);
        }
        Map<String, String> all = new LinkedHashMap<>(params);
        if ("API_KEY".equals(ConnectorFields.string(call.connection(), "authType"))
                && "QUERY".equals(ConnectorFields.string(call.connection(), "apiKeyPlacement"))) {
            all.put(ConnectorFields.string(call.connection(), "apiKeyName"), call.secrets().getOrDefault("apiKey", ""));
        }
        if (!all.isEmpty()) {
            url.append(url.indexOf("?") >= 0 ? '&' : '?');
            List<String> parts = new ArrayList<>();
            all.forEach((k, v) -> parts.add(encode(k) + "=" + encode(v)));
            url.append(String.join("&", parts));
        }
        try {
            return URI.create(url.toString());
        } catch (IllegalArgumentException e) {
            throw ConnectorFields.bad("The request URL is not valid");
        }
    }

    /** A next-page link with the API key added when the key goes in the query. */
    static URI withQueryKey(Call call, URI next) {
        if (!"API_KEY".equals(ConnectorFields.string(call.connection(), "authType"))
                || !"QUERY".equals(ConnectorFields.string(call.connection(), "apiKeyPlacement"))) {
            return next;
        }
        String name = encode(ConnectorFields.string(call.connection(), "apiKeyName")) + "=";
        String query = next.getRawQuery();
        if (query != null && ("&" + query).contains("&" + name)) {
            return next;
        }
        String value = encode(call.secrets().getOrDefault("apiKey", ""));
        String text = next.toString();
        int hash = text.indexOf('#');
        String base = hash < 0 ? text : text.substring(0, hash);
        return URI.create(base + (query == null ? "?" : "&") + name + value);
    }

    static Map<String, String> headers(Call call) {
        Map<String, Object> c = call.connection();
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Accept", "application/json");
        headers.put("User-Agent", "EasyBi");
        headers.putAll(ConnectorFields.stringMap(c, "headers"));
        switch (value(c, "authType", "NONE")) {
            case "BEARER" -> headers.put("Authorization", "Bearer " + call.secrets().getOrDefault("token", ""));
            case "BASIC" -> headers.put("Authorization", "Basic " + Base64.getEncoder().encodeToString(
                    (ConnectorFields.string(c, "username") + ":" + call.secrets().getOrDefault("password", ""))
                            .getBytes(StandardCharsets.UTF_8)));
            case "API_KEY" -> {
                if (!"QUERY".equals(ConnectorFields.string(c, "apiKeyPlacement"))) {
                    headers.put(ConnectorFields.string(c, "apiKeyName"), call.secrets().getOrDefault("apiKey", ""));
                }
            }
            default -> {
            }
        }
        return headers;
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private static String value(Map<String, Object> config, String name, String fallback) {
        String value = ConnectorFields.string(config, name);
        return value == null || value.isBlank() ? fallback : value;
    }

    // ---- responses -----------------------------------------------------------------------------------------------

    static Object parse(byte[] body) {
        if (new String(body, StandardCharsets.UTF_8).isBlank()) {
            return null;
        }
        try {
            return MAPPER.readValue(body, Object.class);
        } catch (JacksonException e) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "The API did not answer with JSON");
        }
    }

    /** The records the path points at, flattened. A single object counts as one record. */
    static List<Map<String, String>> records(Object document, String recordsPath) {
        if (document == null) {
            return List.of();
        }
        Object found;
        try {
            found = JsonPath.using(JSON).parse(document).read(recordsPath);
        } catch (InvalidPathException e) {
            throw ConnectorFields.bad("The records path '" + recordsPath + "' is not valid JSONPath");
        }
        List<Object> items = found instanceof List<?> list ? new ArrayList<>(list)
                : found == null ? List.of() : List.of(found);
        if (items.size() == 1 && items.getFirst() instanceof List<?> nested) {
            items = new ArrayList<>(nested);
        }
        List<Map<String, String>> records = new ArrayList<>(items.size());
        for (Object item : items) {
            Map<String, String> flat = new LinkedHashMap<>();
            if (item instanceof Map<?, ?> map) {
                flatten("", map, flat, 0);
            } else {
                flat.put("value", scalar(item));
            }
            records.add(flat);
        }
        return records;
    }

    private static void flatten(String prefix, Map<?, ?> map, Map<String, String> into, int depth) {
        for (Map.Entry<?, ?> e : map.entrySet()) {
            String key = prefix + e.getKey();
            Object v = e.getValue();
            if (v instanceof Map<?, ?> nested && depth < MAX_DEPTH) {
                flatten(key + ".", nested, into, depth + 1);
            } else {
                into.put(key, scalar(v));
            }
        }
    }

    static String scalar(Object v) {
        return switch (v) {
            case null -> null;
            case String s -> s;
            case Boolean b -> b.toString();
            case BigDecimal d -> d.signum() == 0 ? "0" : d.stripTrailingZeros().toPlainString();
            case BigInteger i -> i.toString();
            case Double d -> Double.isFinite(d) ? BigDecimal.valueOf(d).stripTrailingZeros().toPlainString() : null;
            case Float f -> Float.isFinite(f) ? new BigDecimal(f.toString()).stripTrailingZeros().toPlainString()
                    : null;
            case Number n -> n.toString();
            case Map<?, ?> m -> MAPPER.writeValueAsString(m);
            case List<?> l -> MAPPER.writeValueAsString(l);
            default -> String.valueOf(v);
        };
    }

    static String cursor(Object document, String path) {
        if (path == null) {
            return null;
        }
        try {
            Object value = JsonPath.using(JSON).parse(document).read(path);
            String text = value instanceof List<?> l ? (l.isEmpty() ? null : scalar(l.getFirst())) : scalar(value);
            return text == null || text.isBlank() ? null : text;
        } catch (InvalidPathException e) {
            return null;
        }
    }

    static URI linkNext(RestClient.Response response) {
        String link = response.header("Link");
        if (link == null) {
            return null;
        }
        Matcher m = LINK_NEXT.matcher(link);
        try {
            return m.find() ? response.uri().resolve(m.group(1).trim()) : null;
        } catch (IllegalArgumentException e) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "The API's next-page link is not a valid URL");
        }
    }

    /** Column source names in order of first appearance over the records. */
    static List<String> keys(List<Map<String, String>> records) {
        Set<String> keys = new LinkedHashSet<>();
        records.forEach(r -> keys.addAll(r.keySet()));
        return List.copyOf(keys);
    }
}
