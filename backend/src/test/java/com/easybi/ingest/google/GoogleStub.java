package com.easybi.ingest.google;

import com.easybi.ingest.IngestProperties;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;

/**
 * A local HTTP server standing in for every Google endpoint (no network): answers are registered per path (the
 * longest registered prefix of "path?query" wins) and every request is recorded.
 */
final class GoogleStub implements AutoCloseable {

    record Request(String method, String target, Map<String, List<String>> headers, String body) {
        String header(String name) {
            return headers.entrySet().stream().filter(e -> e.getKey().equalsIgnoreCase(name))
                    .map(e -> e.getValue().getFirst()).findFirst().orElse(null);
        }
    }

    record Answer(int status, String contentType, String body, String location) {
        static Answer json(String body) {
            return new Answer(200, "application/json", body, null);
        }

        static Answer of(int status, String contentType, String body) {
            return new Answer(status, contentType, body, null);
        }

        static Answer redirect(String location) {
            return new Answer(302, "text/plain", "", location);
        }
    }

    private final HttpServer server;
    private final Map<String, Function<Request, Answer>> routes = new ConcurrentHashMap<>();
    final List<Request> requests = new CopyOnWriteArrayList<>();

    GoogleStub() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String target = exchange.getRequestURI().getRawPath()
                    + (exchange.getRequestURI().getRawQuery() == null ? "" : "?" + exchange.getRequestURI().getRawQuery());
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            Request request = new Request(exchange.getRequestMethod(), target, Map.copyOf(exchange.getRequestHeaders()),
                    body);
            requests.add(request);
            Answer answer = routes.entrySet().stream().filter(e -> target.startsWith(e.getKey()))
                    .max(Map.Entry.comparingByKey(java.util.Comparator.comparingInt(String::length)))
                    .map(e -> e.getValue().apply(request)).orElse(Answer.of(404, "application/json",
                            "{\"error\":{\"message\":\"no route\"}}"));
            byte[] bytes = answer.body().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", answer.contentType());
            if (answer.location() != null) {
                exchange.getResponseHeaders().add("Location", answer.location());
            }
            exchange.sendResponseHeaders(answer.status(), bytes.length == 0 ? -1 : bytes.length);
            if (bytes.length > 0) {
                exchange.getResponseBody().write(bytes);
            }
            exchange.close();
        });
        server.start();
    }

    void on(String prefix, Function<Request, Answer> answer) {
        routes.put(prefix, answer);
    }

    void on(String prefix, Answer answer) {
        routes.put(prefix, r -> answer);
    }

    String base() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    /** Every Google endpoint on this stub. */
    GoogleEndpoints endpoints() {
        return new GoogleEndpoints(URI.create(base()), URI.create(base()), URI.create(base()),
                URI.create(base() + "/token"));
    }

    GoogleHttp http() {
        return new GoogleHttp(new IngestProperties(null, null, null, null), endpoints());
    }

    List<Request> requestsTo(String prefix) {
        return requests.stream().filter(r -> r.target().startsWith(prefix)).toList();
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
