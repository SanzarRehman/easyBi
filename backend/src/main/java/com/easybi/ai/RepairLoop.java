package com.easybi.ai;

import com.easybi.ai.AiGateway.Feature;
import com.easybi.ai.provider.AiCompletion;
import com.easybi.ai.provider.AiException;
import com.easybi.ai.provider.AiPrompt;
import com.easybi.ai.provider.AiPrompt.AiMessage;
import com.easybi.common.ApiException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.JsonNode;

/**
 * Asks the model, validates its JSON with EasyBi's own rules, and on a validation error sends the error back for
 * correction, up to {@code repairRounds} times. Validation errors are {@link Invalid} or the user-facing 400, 403
 * and 409 errors of the query compiler and dataset resolver; anything else ends the loop at once.
 *
 * <p>Gives up with 502 when the last answer was not JSON at all, and with 422 (naming the last validation error)
 * when it was JSON that never passed validation.
 */
public final class RepairLoop {

    private static final Set<HttpStatus> REPAIRABLE = Set.of(HttpStatus.BAD_REQUEST, HttpStatus.FORBIDDEN,
            HttpStatus.CONFLICT);
    static final int MAX_ECHOED_ANSWER = 6000;

    private RepairLoop() {
    }

    /** A problem with the model's answer that it can be asked to fix; the message is shown to the model. */
    public static class Invalid extends RuntimeException {
        public Invalid(String message) {
            super(message);
        }
    }

    @FunctionalInterface
    public interface Interpreter<T> {
        T interpret(JsonNode answer);
    }

    public record Outcome<T>(T value, int repairs) {
    }

    public record Request(String actor, Feature feature, String system, String question, String schemaName,
                          Map<String, Object> schema, Map<String, ?> auditContext, int repairRounds,
                          String failureMessage) {
    }

    public static <T> Outcome<T> run(AiGateway ai, Request request, Interpreter<T> interpreter) {
        List<AiMessage> messages = new ArrayList<>(List.of(AiMessage.user(request.question())));
        String lastError = null;
        boolean lastUnreadable = false;
        for (int round = 0; round <= request.repairRounds(); round++) {
            AiCompletion completion = ai.complete(request.actor(), request.feature(), new AiPrompt(request.system(),
                    messages, request.schemaName(), request.schema()), request.auditContext());
            String feedback;
            if (completion.json() == null) {
                lastUnreadable = true;
                lastError = "Your answer did not contain a JSON object.";
                feedback = lastError;
            } else {
                try {
                    return new Outcome<>(interpreter.interpret(completion.json()), round);
                } catch (Invalid e) {
                    lastUnreadable = false;
                    lastError = e.getMessage();
                    feedback = lastError;
                } catch (AiException e) {
                    throw e;
                } catch (ApiException e) {
                    if (!REPAIRABLE.contains(e.status())) {
                        throw e;
                    }
                    lastUnreadable = false;
                    lastError = e.getMessage();
                    feedback = RepairFeedback.describe(e, completion.json());
                }
            }
            messages.add(AiMessage.assistant(PromptData.cap(completion.text(), MAX_ECHOED_ANSWER)));
            messages.add(AiMessage.user("EasyBi could not use your answer: " + feedback
                    + "\nCorrect it and answer again with the complete JSON object only."));
        }
        if (lastUnreadable) {
            throw AiException.unreadable();
        }
        throw new AiException(HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_ANSWER",
                request.failureMessage() + ": " + lastError);
    }
}
