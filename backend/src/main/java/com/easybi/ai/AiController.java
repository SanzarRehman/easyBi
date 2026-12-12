package com.easybi.ai;

import com.easybi.ai.AiGateway.AiStatus;
import com.easybi.ai.ask.AskApi.AskRequest;
import com.easybi.ai.ask.AskApi.AskResponse;
import com.easybi.ai.ask.AskClarifications;
import com.easybi.ai.explain.ExplainApi.ExplainRequest;
import com.easybi.ai.explain.ExplainApi.ExplainResponse;
import com.easybi.ai.explain.ExplainService;
import com.easybi.identity.AppUser;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The AI assistant for every signed-in user: status, Ask (question to report draft) and Explain (result insights).
 * Workspace membership, dataset status and row and column policies decide what each user can ask about.
 */
@RestController
@RequestMapping("/api/ai")
public class AiController {

    private final AiGateway ai;
    private final AskClarifications ask;
    private final ExplainService explain;

    public AiController(AiGateway ai, AskClarifications ask, ExplainService explain) {
        this.ai = ai;
        this.ask = ask;
        this.explain = explain;
    }

    @GetMapping("/status")
    public AiStatus status(@AuthenticationPrincipal AppUser user) {
        return ai.status(user);
    }

    /** A question, or (with {@code clarificationId} and {@code choice}) the answer to a clarification Ask asked. */
    @PostMapping("/ask")
    public AskResponse ask(@AuthenticationPrincipal AppUser user, @RequestBody AskRequest body) {
        return ask.ask(user, body);
    }

    @PostMapping("/explain")
    public ExplainResponse explain(@AuthenticationPrincipal AppUser user, @RequestBody ExplainRequest body) {
        return explain.explain(user, body);
    }
}
