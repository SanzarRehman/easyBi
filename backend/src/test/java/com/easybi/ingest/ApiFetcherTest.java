package com.easybi.ingest;

import com.easybi.common.ApiException;
import com.easybi.connector.TestResult;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** REST API reading against a local stub server: auth, pagination, flattening, redirects and SSRF rules. */
class ApiFetcherTest {

    private HttpServer server;
    private String base;
    private final List<Seen> seen = new CopyOnWriteArrayList<>();
    private final Map<String, Handler> routes = new HashMap<>();

    record Seen(String method, String uri, String authorization, String apiKey, String body) {
    }

    interface Handler {
        void handle(HttpExchange exchange) throws IOException;
    }

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            seen.add(new Seen(exchange.getRequestMethod(), exchange.getRequestURI().toString(),
                    exchange.getRequestHeaders().getFirst("Authorization"),
                    exchange.getRequestHeaders().getFirst("X-API-Key"), body));
            Handler h = routes.get(exchange.getRequestURI().getPath());
            if (h == null) {
                send(exchange, 404, "{}");
            } else {
                h.handle(exchange);
            }
        });
        server.start();
        base = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private static void send(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    private static Map<String, String> query(HttpExchange exchange) {
        Map<String, String> q = new HashMap<>();
        String raw = exchange.getRequestURI().getQuery();
        if (raw != null) {
            for (String part : raw.split("&")) {
                String[] kv = part.split("=", 2);
                q.put(kv[0], kv.length > 1 ? kv[1] : "");
            }
        }
        return q;
    }

    private static ApiFetcher fetcher(String allowedHosts, int maxResponseMb) {
        IngestProperties p = new IngestProperties(null, null,
                new IngestProperties.Api(allowedHosts, false, maxResponseMb, 1000, 2), null);
        return new ApiFetcher(new RestClient(new SsrfGuard(p), p), p);
    }

    private ApiFetcher fetcher() {
        return fetcher("127.0.0.1", 1);
    }

    private Map<String, Object> connection(Object... pairs) {
        Map<String, Object> m = new HashMap<>(Map.of("baseUrl", base + "/v1", "timeoutSeconds", 5L, "maxPages",
                100L));
        for (int i = 0; i < pairs.length; i += 2) {
            m.put((String) pairs[i], pairs[i + 1]);
        }
        return m;
    }

    private static Map<String, Object> request(Object... pairs) {
        Map<String, Object> m = new HashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            m.put((String) pairs[i], pairs[i + 1]);
        }
        return m;
    }

    private static List<Map<String, String>> all(ApiFetcher f, ApiFetcher.Call call) {
        List<Map<String, String>> out = new ArrayList<>();
        f.fetch(call, Integer.MAX_VALUE, page -> out.addAll(page));
        return out;
    }

    @Test
    void recordsAreFlattenedFromTheRecordsPath() {
        routes.put("/v1/orders", ex -> send(ex, 200, """
                {"data": {"items": [
                  {"id": 1, "amount": 12.50, "paid": true, "customer": {"name": "Ann", "address": {"city": "Oslo"}},
                   "tags": ["a", "b"], "note": null},
                  {"id": 2, "amount": 1e2, "extra": "x"}
                ]}}"""));
        List<Map<String, String>> records = all(fetcher(), new ApiFetcher.Call(connection(), Map.of(),
                request("path", "orders", "recordsPath", "$.data.items")));
        assertThat(records).hasSize(2);
        assertThat(records.get(0)).containsEntry("id", "1").containsEntry("amount", "12.5")
                .containsEntry("paid", "true").containsEntry("customer.name", "Ann")
                .containsEntry("customer.address.city", "Oslo").containsEntry("tags", "[\"a\",\"b\"]")
                .containsEntry("note", null);
        assertThat(records.get(1)).containsEntry("amount", "100").containsEntry("extra", "x");
        assertThat(ApiFetcher.keys(records)).startsWith("id", "amount", "paid", "customer.name");
        assertThat(seen.getFirst().uri()).isEqualTo("/v1/orders");
        assertThat(Names.columns(List.of("customer.address.city"))).containsExactly("customer_address_city");
    }

    @Test
    void scalarsAndSingleObjectsAreRecordsToo() {
        assertThat(ApiFetcher.records(List.of(1, "x"), "$")).containsExactly(Map.of("value", "1"),
                Map.of("value", "x"));
        assertThat(ApiFetcher.records(Map.of("a", 1), "$")).containsExactly(Map.of("a", "1"));
        assertThat(ApiFetcher.records(Map.of("a", 1), "$.missing")).isEmpty();
        assertThat(ApiFetcher.records(null, "$")).isEmpty();
        assertThatThrownBy(() -> ApiFetcher.records(Map.of(), "$[?(")).hasMessageContaining("not valid JSONPath");
        assertThat(ApiFetcher.scalar(Double.NaN)).isNull();
        assertThat(ApiFetcher.scalar(1.5f)).isEqualTo("1.5");
        assertThat(ApiFetcher.scalar(new java.math.BigInteger("12345678901234567890")))
                .isEqualTo("12345678901234567890");
    }

    @Test
    void authenticationGoesInHeadersOrTheQuery() {
        routes.put("/v1", ex -> send(ex, 200, "[]"));
        ApiFetcher f = fetcher();
        all(f, new ApiFetcher.Call(connection("authType", "BEARER"), Map.of("token", "tok"), Map.of()));
        all(f, new ApiFetcher.Call(connection("authType", "BASIC", "username", "u"), Map.of("password", "p"),
                Map.of()));
        all(f, new ApiFetcher.Call(connection("authType", "API_KEY", "apiKeyName", "X-API-Key"),
                Map.of("apiKey", "k1"), Map.of()));
        all(f, new ApiFetcher.Call(connection("authType", "API_KEY", "apiKeyName", "key", "apiKeyPlacement",
                "QUERY", "headers", Map.of("X-Tenant", "t")), Map.of("apiKey", "k 2"), Map.of()));
        assertThat(seen.get(0).authorization()).isEqualTo("Bearer tok");
        assertThat(seen.get(1).authorization()).isEqualTo("Basic dTpw");
        assertThat(seen.get(2).apiKey()).isEqualTo("k1");
        assertThat(seen.get(3).uri()).isEqualTo("/v1?key=k%202");
        assertThat(seen.get(3).apiKey()).isNull();
    }

    @Test
    void postSendsTheJsonBody() {
        routes.put("/v1/search", ex -> send(ex, 200, "{\"rows\":[{\"a\":1}]}"));
        List<Map<String, String>> rows = all(fetcher(), new ApiFetcher.Call(connection(), Map.of(),
                request("path", "/search", "method", "POST", "body", "{\"q\":1}", "recordsPath", "$.rows",
                        "queryParams", Map.of("x", "1"))));
        assertThat(rows).containsExactly(Map.of("a", "1"));
        assertThat(seen.getFirst()).isEqualTo(new Seen("POST", "/v1/search?x=1", null, null, "{\"q\":1}"));
        assertThatThrownBy(() -> all(fetcher(), new ApiFetcher.Call(connection(), Map.of(),
                request("method", "POST", "body", "{bad")))).hasMessageContaining("not valid JSON");
    }

    @Test
    void pageNumberPaginationStopsOnAShortPage() {
        routes.put("/v1/items", ex -> {
            int page = Integer.parseInt(query(ex).get("p"));
            send(ex, 200, page < 3 ? "[{\"n\":" + page + "},{\"n\":" + page + "}]" : "[{\"n\":3}]");
        });
        List<Map<String, String>> rows = all(fetcher(), new ApiFetcher.Call(connection(), Map.of(),
                request("path", "items", "pagination", "PAGE_NUMBER", "pageParam", "p", "startPage", 1L,
                        "pageSizeParam", "size", "pageSize", 2L)));
        assertThat(rows).hasSize(5);
        assertThat(seen).extracting(Seen::uri).containsExactly("/v1/items?p=1&size=2", "/v1/items?p=2&size=2",
                "/v1/items?p=3&size=2");
    }

    @Test
    void offsetPaginationAndThePageCap() {
        routes.put("/v1/items", ex -> {
            int offset = Integer.parseInt(query(ex).get("offset"));
            send(ex, 200, offset < 4 ? "[{\"n\":" + offset + "},{\"n\":" + (offset + 1) + "}]" : "[]");
        });
        List<Map<String, String>> rows = all(fetcher(), new ApiFetcher.Call(connection(), Map.of(),
                request("path", "items", "pagination", "OFFSET_LIMIT", "pageSize", 2L)));
        assertThat(rows).extracting(r -> r.get("n")).containsExactly("0", "1", "2", "3");
        assertThat(seen.getLast().uri()).isEqualTo("/v1/items?offset=4&limit=2");

        seen.clear();
        List<Map<String, String>> capped = all(fetcher(), new ApiFetcher.Call(connection("maxPages", 1L), Map.of(),
                request("path", "items", "pagination", "OFFSET_LIMIT", "pageSize", 2L)));
        assertThat(capped).hasSize(2);
        assertThat(seen).hasSize(1);
    }

    @Test
    void cursorPagination() {
        routes.put("/v1/feed", ex -> {
            String cursor = query(ex).get("after");
            send(ex, 200, cursor == null ? "{\"items\":[{\"a\":1}],\"next\":\"c2\"}"
                    : "{\"items\":[{\"a\":2}],\"next\":null}");
        });
        List<Map<String, String>> rows = all(fetcher(), new ApiFetcher.Call(connection(), Map.of(),
                request("path", "feed", "recordsPath", "$.items", "pagination", "CURSOR", "cursorPath", "$.next",
                        "cursorParam", "after")));
        assertThat(rows).extracting(r -> r.get("a")).containsExactly("1", "2");
        assertThat(seen).extracting(Seen::uri).containsExactly("/v1/feed", "/v1/feed?after=c2");
    }

    @Test
    void linkHeaderPagination() {
        routes.put("/v1/list", ex -> {
            if (!"2".equals(query(ex).get("page"))) {
                ex.getResponseHeaders().add("Link", "<" + base + "/v1/list?page=2>; rel=\"next\", <x>; rel=\"last\"");
            }
            send(ex, 200, "[{\"a\":1}]");
        });
        assertThat(all(fetcher(), new ApiFetcher.Call(connection(), Map.of(),
                request("path", "list", "pagination", "LINK_HEADER")))).hasSize(2);
        assertThat(seen.getLast().uri()).isEqualTo("/v1/list?page=2");
    }

    @Test
    void nextPageLinksStayOnTheApiHostAndKeepTheQueryKey() {
        routes.put("/v1/away", ex -> {
            ex.getResponseHeaders().add("Link", "<http://localhost:" + server.getAddress().getPort()
                    + "/v1/away?page=2>; rel=next");
            send(ex, 200, "[{\"a\":1}]");
        });
        routes.put("/v1/keyed", ex -> {
            if (!"2".equals(query(ex).get("page"))) {
                ex.getResponseHeaders().add("Link", "</v1/keyed?page=2>; rel=\"next\"");
            }
            send(ex, 200, "[{\"a\":1}]");
        });
        assertThatThrownBy(() -> all(fetcher("127.0.0.1,localhost", 1), new ApiFetcher.Call(connection(),
                Map.of(), request("path", "away", "pagination", "LINK_HEADER"))))
                .hasMessageContaining("another host");
        seen.clear();
        all(fetcher(), new ApiFetcher.Call(connection("authType", "API_KEY", "apiKeyName", "key",
                "apiKeyPlacement", "QUERY"), Map.of("apiKey", "k"), request("path", "keyed", "pagination",
                "LINK_HEADER")));
        assertThat(seen).extracting(Seen::uri).containsExactly("/v1/keyed?key=k", "/v1/keyed?page=2&key=k");
        ApiFetcher.Call plain = new ApiFetcher.Call(connection(), Map.of(), Map.of());
        URI next = URI.create("http://h/x?page=2");
        assertThat(ApiFetcher.withQueryKey(plain, next)).isSameAs(next);
    }

    @Test
    void errorsAreClear() {
        routes.put("/v1/denied", ex -> send(ex, 401, "{}"));
        routes.put("/v1/broken", ex -> send(ex, 500, "{}"));
        routes.put("/v1/html", ex -> send(ex, 200, "<html>"));
        routes.put("/v1/huge", ex -> send(ex, 200, "[\"" + "x".repeat(1024 * 1024) + "\"]"));
        ApiFetcher f = fetcher();
        assertThatThrownBy(() -> all(f, new ApiFetcher.Call(connection(), Map.of(), request("path", "denied"))))
                .hasMessageContaining("rejected the credentials (HTTP 401)");
        assertThatThrownBy(() -> all(f, new ApiFetcher.Call(connection(), Map.of(), request("path", "broken"))))
                .hasMessage("The API answered HTTP 500");
        assertThatThrownBy(() -> all(f, new ApiFetcher.Call(connection(), Map.of(), request("path", "html"))))
                .hasMessage("The API did not answer with JSON");
        assertThatThrownBy(() -> all(f, new ApiFetcher.Call(connection(), Map.of(), request("path", "huge"))))
                .hasMessageContaining("larger than 1 MB");
        assertThatThrownBy(() -> all(f, new ApiFetcher.Call(connection(), Map.of(),
                request("path", "https://evil.example/x")))).hasMessageContaining("relative");
        assertThatThrownBy(() -> all(f, new ApiFetcher.Call(connection("headers", Map.of("Host", "x")), Map.of(),
                request()))).hasMessageContaining("header is not allowed");
    }

    @Test
    void redirectsAreCheckedAndDropCredentialsForOtherHosts() {
        String other = "http://localhost:" + server.getAddress().getPort();
        routes.put("/v1/same", ex -> {
            ex.getResponseHeaders().add("Location", "/v1/target");
            send(ex, 302, "");
        });
        routes.put("/v1/cross", ex -> {
            ex.getResponseHeaders().add("Location", other + "/v1/target");
            send(ex, 307, "");
        });
        routes.put("/v1/loop", ex -> {
            ex.getResponseHeaders().add("Location", "/v1/loop");
            send(ex, 302, "");
        });
        routes.put("/v1/target", ex -> send(ex, 200, "[{\"ok\":true}]"));
        ApiFetcher both = fetcher("127.0.0.1,localhost", 1);
        assertThat(all(both, new ApiFetcher.Call(connection("authType", "BEARER"), Map.of("token", "t"),
                request("path", "same")))).hasSize(1);
        assertThat(seen.get(1).authorization()).as("same host keeps auth").isEqualTo("Bearer t");
        seen.clear();
        all(both, new ApiFetcher.Call(connection("authType", "BEARER"), Map.of("token", "t"),
                request("path", "cross")));
        assertThat(seen.get(1).authorization()).as("another host never gets credentials").isNull();
        assertThatThrownBy(() -> all(fetcher(), new ApiFetcher.Call(connection(), Map.of(),
                request("path", "cross")))).as("a redirect to a host that is not allowed")
                .hasMessageContaining("private or local network");
        assertThatThrownBy(() -> all(both, new ApiFetcher.Call(connection(), Map.of(), request("path", "loop"))))
                .hasMessageContaining("redirected too often");
    }

    @Test
    void connectionTestReportsReachabilityAndCredentials() {
        routes.put("/v1", ex -> {
            if ("Bearer good".equals(ex.getRequestHeaders().getFirst("Authorization"))) {
                send(ex, 200, "{}");
            } else {
                send(ex, 403, "{}");
            }
        });
        TestResult ok = fetcher().test(connection("authType", "BEARER"), Map.of("token", "good"));
        assertThat(ok.ok()).isTrue();
        assertThat(ok.message()).isEqualTo("Reached the API (HTTP 200)");
        TestResult denied = fetcher().test(connection("authType", "BEARER"), Map.of("token", "bad"));
        assertThat(denied.ok()).isFalse();
        assertThat(denied.message()).contains("HTTP 403").doesNotContain("bad");
        TestResult refused = fetcher("", 1).test(connection(), Map.of());
        assertThat(refused.ok()).isFalse();
        assertThat(refused.message()).contains("private or local network");
    }

    @Test
    void ssrfGuardRefusesInternalAddresses() throws Exception {
        IngestProperties strict = new IngestProperties(null, null, null, null);
        SsrfGuard guard = new SsrfGuard(strict);
        for (String url : List.of("http://127.0.0.1/", "http://localhost:8080/", "http://169.254.169.254/latest",
                "http://10.1.2.3/", "http://192.168.0.1/", "http://172.16.5.5/", "http://[::1]/", "http://0.0.0.0/",
                "http://100.64.0.1/", "http://[fd00::1]/", "http://[::ffff:10.0.0.1]/", "http://224.0.0.1/")) {
            assertThatThrownBy(() -> guard.check(URI.create(url))).as(url).isInstanceOf(ApiException.class)
                    .hasMessageContaining("private or local network");
        }
        assertThatThrownBy(() -> guard.check(URI.create("ftp://example.com/"))).hasMessageContaining("http");
        assertThatThrownBy(() -> guard.check(URI.create("http://user:pw@example.com/")))
                .hasMessageContaining("credentials");
        assertThatThrownBy(() -> guard.check(URI.create("file:///etc/passwd"))).hasMessageContaining("http");
        assertThat(SsrfGuard.internal(InetAddress.getByName("8.8.8.8"))).isFalse();
        assertThat(SsrfGuard.internal(InetAddress.getByName("2001:4860:4860::8888"))).isFalse();

        SsrfGuard wildcard = new SsrfGuard(new IngestProperties(null, null,
                new IngestProperties.Api("*.corp.example, 10.0.0.5", false, null, null, null), null));
        assertThat(wildcard.hostAllowed("api.corp.example")).isTrue();
        assertThat(wildcard.hostAllowed("evilcorp.example")).isFalse();
        assertThat(wildcard.hostAllowed("10.0.0.5")).isTrue();
        wildcard.check(URI.create("http://10.0.0.5/"));
        new SsrfGuard(new IngestProperties(null, null, new IngestProperties.Api(null, true, null, null, null), null))
                .check(URI.create("http://127.0.0.1/"));
    }

    @Test
    void timeoutsAreReported() {
        routes.put("/v1/slow", ex -> {
            try {
                Thread.sleep(3000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            send(ex, 200, "[]");
        });
        IngestProperties p = new IngestProperties(null, null, new IngestProperties.Api("127.0.0.1", false, 1, 10, 2),
                null);
        RestClient client = new RestClient(new SsrfGuard(p), p);
        assertThatThrownBy(() -> client.send("GET", URI.create(base + "/v1/slow"), Map.of(), null,
                Duration.ofMillis(300))).hasMessage("The API did not answer in time");
    }
}
