package com.easybi.ai;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.function.Function;

/**
 * A fake model server on a random local port: records every request and answers from a queue of canned responses,
 * falling back to a default responder. No real model or API is ever called in tests.
 */
public final class StubAiServer implements AutoCloseable {

    public record Received(String method, String path, String query, Map<String, List<String>> headers,
                           String body) {
        public String header(String name) {
            for (Map.Entry<String, List<String>> e : headers.entrySet()) {
                if (e.getKey().equalsIgnoreCase(name)) {
                    return e.getValue().getFirst();
                }
            }
            return null;
        }
    }

    public record Reply(int status, String body, Duration delay) {
        public static Reply ok(String body) {
            return new Reply(200, body, Duration.ZERO);
        }

        public static Reply status(int status, String body) {
            return new Reply(status, body, Duration.ZERO);
        }
    }

    private final HttpServer server;
    private final Deque<Reply> queue = new ConcurrentLinkedDeque<>();
    private final List<Received> received = new CopyOnWriteArrayList<>();
    private volatile Function<Received, Reply> fallback = r -> Reply.status(500, "{\"error\":\"no reply queued\"}");

    public StubAiServer() {
        try {
            server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        server.createContext("/", this::handle);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.start();
    }

    public String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    public StubAiServer enqueue(Reply reply) {
        queue.addLast(reply);
        return this;
    }

    public void fallback(Function<Received, Reply> responder) {
        this.fallback = responder;
    }

    public List<Received> received() {
        return new ArrayList<>(received);
    }

    public void reset() {
        queue.clear();
        received.clear();
        fallback = r -> Reply.status(500, "{\"error\":\"no reply queued\"}");
    }

    private void handle(HttpExchange exchange) throws IOException {
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        Received request = new Received(exchange.getRequestMethod(), exchange.getRequestURI().getPath(),
                exchange.getRequestURI().getRawQuery(), Map.copyOf(exchange.getRequestHeaders()), body);
        received.add(request);
        Reply reply = queue.pollFirst();
        if (reply == null) {
            reply = fallback.apply(request);
        }
        if (!reply.delay().isZero()) {
            try {
                Thread.sleep(reply.delay());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        byte[] bytes = reply.body().getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(reply.status(), bytes.length == 0 ? -1 : bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        } catch (IOException e) {
            // the client gave up (timeout tests)
        }
    }

    @Override
    public void close() {
        server.stop(0);
    }

    /** An OpenAI Chat Completions answer whose message content is {@code content}. */
    public static String chat(String content) {
        return "{\"id\":\"cmpl-1\",\"model\":\"stub-model\",\"choices\":[{\"index\":0,\"message\":{\"role\":"
                + "\"assistant\",\"content\":" + quote(content) + "},\"finish_reason\":\"stop\"}],"
                + "\"usage\":{\"prompt_tokens\":11,\"completion_tokens\":7,\"total_tokens\":18}}";
    }

    public static String quote(String text) {
        StringBuilder s = new StringBuilder("\"");
        for (char c : text.toCharArray()) {
            switch (c) {
                case '"' -> s.append("\\\"");
                case '\\' -> s.append("\\\\");
                case '\n' -> s.append("\\n");
                case '\r' -> s.append("\\r");
                case '\t' -> s.append("\\t");
                default -> {
                    if (c < 0x20) {
                        s.append(String.format("\\u%04x", (int) c));
                    } else {
                        s.append(c);
                    }
                }
            }
        }
        return s.append('"').toString();
    }

    /** Dimension of the vectors {@link #embeddings} returns. */
    public static final int EMBEDDING_DIMENSION = 64;

    /** Words the stub embedder treats as meaning the same (so a question can match by meaning, not by words). */
    private static final Map<String, String> SAME_MEANING = Map.of("purchase", "order", "purchases", "order",
            "area", "region", "areas", "region", "territory", "region");

    /**
     * An OpenAI embeddings answer for a request body: a deterministic bag-of-words vector per input text (words
     * hashed into {@value #EMBEDDING_DIMENSION} buckets, a few synonyms folded together, normalised), in order.
     */
    public static String embeddings(String requestBody) {
        tools.jackson.databind.JsonNode body = tools.jackson.databind.json.JsonMapper.builder().build()
                .readTree(requestBody);
        StringBuilder out = new StringBuilder("{\"object\":\"list\",\"model\":\"stub-embed\",\"data\":[");
        int i = 0;
        for (tools.jackson.databind.JsonNode input : body.path("input")) {
            float[] v = bagOfWords(input.asString());
            out.append(i == 0 ? "" : ",").append("{\"object\":\"embedding\",\"index\":").append(i)
                    .append(",\"embedding\":[");
            for (int d = 0; d < v.length; d++) {
                out.append(d == 0 ? "" : ",").append(v[d]);
            }
            out.append("]}");
            i++;
        }
        return out.append("]}").toString();
    }

    static float[] bagOfWords(String text) {
        float[] v = new float[EMBEDDING_DIMENSION];
        for (String raw : text.toLowerCase(java.util.Locale.ROOT).split("[^a-z0-9]+")) {
            if (raw.length() < 2) {
                continue;
            }
            String word = SAME_MEANING.getOrDefault(raw, raw);
            if (word.length() > 3 && word.endsWith("s") && !word.endsWith("ss") && !word.endsWith("us")) {
                word = word.substring(0, word.length() - 1);
            }
            v[Math.floorMod(word.hashCode(), EMBEDDING_DIMENSION)] += 1;
        }
        double norm = 0;
        for (float x : v) {
            norm += x * x;
        }
        if (norm == 0) {
            v[0] = 1;
            return v;
        }
        for (int d = 0; d < v.length; d++) {
            v[d] = (float) (v[d] / Math.sqrt(norm));
        }
        return v;
    }
}
