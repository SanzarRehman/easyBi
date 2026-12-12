package com.easybi.ai;

import com.easybi.SemanticTestSupport;
import com.easybi.ai.StubAiServer.Reply;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.JsonNode;

/**
 * Base for tests with the AI assistant switched on, talking to {@link StubAiServer} as an OpenAI-compatible server.
 * All subclasses share one application context and one stub; no real model is ever called. An embedding model is
 * configured, but nothing is embedded unless a test rebuilds the embeddings (and it removes them afterwards), so
 * Ask stays keyword-only, and the stub embeds deterministically ({@link StubAiServer#embeddings}).
 */
@TestPropertySource(properties = {
        "easybi.ai.enabled=true",
        "easybi.ai.provider=OPENAI_COMPATIBLE",
        "easybi.ai.model=stub-model",
        "easybi.ai.embedding-model=stub-embed",
        "easybi.ai.api-key=stub-key-123",
        "easybi.ai.descriptions.job-concurrency=1",
        "easybi.ai.descriptions.refresh-search=false",
        "easybi.ai.timeout-seconds=10",
        "easybi.ai.rate-limit-per-minute=8",
        // The single-pass proposal; AskAgentIT switches the agent on in its own context.
        "easybi.ai.agent.enabled=false"})
public abstract class AiIntegrationTest extends SemanticTestSupport {

    protected static final StubAiServer STUB = new StubAiServer();

    protected static final String DESCRIPTION = """
            {"table": "Stub description of the table.",
             "columns": [{"name": "id", "description": "Identifier"},
                         {"name": "budget", "description": "Money planned"},
                         {"name": "ghost", "description": "Not a column"}]}""";

    @DynamicPropertySource
    static void stubAddress(DynamicPropertyRegistry registry) {
        registry.add("easybi.ai.base-url", () -> STUB.baseUrl() + "/v1");
    }

    @BeforeEach
    void freshStub() {
        STUB.reset();
        STUB.fallback(AiIntegrationTest::defaultReply);
    }

    /** Embeddings and background description jobs get an answer without queueing one. */
    protected static Reply defaultReply(StubAiServer.Received request) {
        if (request.path().endsWith("/embeddings")) {
            return Reply.ok(StubAiServer.embeddings(request.body()));
        }
        return request.body().contains("BI data catalog") ? Reply.ok(StubAiServer.chat(DESCRIPTION))
                : Reply.status(500, "{\"error\":\"no reply queued\"}");
    }

    protected static void answer(String content) {
        STUB.enqueue(Reply.ok(StubAiServer.chat(content)));
    }

    /** The messages sent to the model in each request, as plain text. */
    protected List<List<String>> sentMessages() {
        List<List<String>> all = new ArrayList<>();
        for (StubAiServer.Received r : STUB.received()) {
            if (r.path().endsWith("/embeddings")) {
                continue;
            }
            List<String> messages = new ArrayList<>();
            for (JsonNode m : json.readTree(r.body()).get("messages")) {
                messages.add(m.get("content").asString());
            }
            all.add(messages);
        }
        return all;
    }

    protected String everythingSent() {
        StringBuilder all = new StringBuilder();
        sentMessages().forEach(m -> all.append(String.join("\n", m)).append('\n'));
        return all.toString();
    }
}
