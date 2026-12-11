package com.easybi.ai.provider;

import java.util.List;
import java.util.Map;

/**
 * One request to the model: a system instruction, the conversation so far (user first, then alternating), and
 * optionally the JSON schema the answer must follow.
 *
 * @param schemaName short identifier of the schema (OpenAI requires one)
 * @param schema     JSON Schema (subset supported by all providers: type, properties, required, items, enum),
 *                   or null for free JSON
 */
public record AiPrompt(String system, List<AiMessage> messages, String schemaName, Map<String, Object> schema) {

    public AiPrompt {
        messages = List.copyOf(messages);
        if (messages.isEmpty() || messages.getFirst().role() != AiMessage.Role.USER) {
            throw new IllegalArgumentException("A prompt starts with a user message");
        }
    }

    public record AiMessage(Role role, String text) {
        public enum Role { USER, ASSISTANT }

        public static AiMessage user(String text) {
            return new AiMessage(Role.USER, text);
        }

        public static AiMessage assistant(String text) {
            return new AiMessage(Role.ASSISTANT, text);
        }
    }
}
