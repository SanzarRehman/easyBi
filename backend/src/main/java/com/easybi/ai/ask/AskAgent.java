package com.easybi.ai.ask;

import com.easybi.ai.AiGateway;
import com.easybi.ai.AiGateway.Feature;
import com.easybi.ai.PromptData;
import com.easybi.ai.RepairFeedback;
import com.easybi.ai.RepairLoop.Invalid;
import com.easybi.ai.ask.AgentTools.ToolResult;
import com.easybi.ai.ask.AskApi.AgentStep;
import com.easybi.ai.ask.AskApi.AgentTrace;
import com.easybi.ai.ask.AskService.Draft;
import com.easybi.ai.provider.AiCompletion;
import com.easybi.ai.provider.AiException;
import com.easybi.ai.provider.AiPrompt;
import com.easybi.ai.provider.AiPrompt.AiMessage;
import com.easybi.common.ApiException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The Ask agent loop. Each step the model either calls tools (several at once) or answers; tool results go back as
 * a data block. The answer is validated with Ask's own rules (tables only from tool results, joins only along
 * verified paths, the query through the compiler with the caller's security); an invalid answer is sent back like a
 * tool error. The loop ends at the step, token or time limit: the model is then told to answer at once.
 */
@Component
class AskAgent {

    /** The agent's draft and how it got there. */
    record Result(Draft draft, AgentTrace trace, int repairs) {
    }

    private static final Set<HttpStatus> REPAIRABLE = Set.of(HttpStatus.BAD_REQUEST, HttpStatus.FORBIDDEN,
            HttpStatus.CONFLICT);
    static final int MAX_ECHOED_ANSWER = 8000;
    static final int MAX_NOTE = 200;
    /** Answers the model may still give once it was told to answer now. */
    static final int FINAL_CHANCES = 2;

    private final AiGateway ai;
    private final AgentTools tools;
    private final JsonMapper json;
    private final Clock clock;

    @Autowired
    AskAgent(AiGateway ai, AgentTools tools, JsonMapper json) {
        this(ai, tools, json, Clock.systemUTC());
    }

    AskAgent(AiGateway ai, AgentTools tools, JsonMapper json, Clock clock) {
        this.ai = ai;
        this.tools = tools;
        this.json = json;
        this.clock = clock;
    }

    /**
     * Answers a question.
     *
     * @param context earlier turns, glossary and chosen joins, as Ask's other prompts get them ("" for none)
     * @throws ApiException 422 when the model finds no answer or reaches none within the limits
     */
    Result run(AgentSession s, String context, String question) {
        Instant start = clock.instant();
        AgentProperties limits = s.limits();
        String system = AgentPrompts.system(s.today(), limits);
        String searched = PromptData.block("search_results", tools.searchData(s, question), json);
        List<AiMessage> messages = new ArrayList<>(List.of(AiMessage.user(AgentPrompts.first(context, question,
                searched))));
        List<AgentStep> steps = new ArrayList<>();
        Usage usage = new Usage();
        int repairs = 0;
        int answerNow = 0;
        String lastProblem = null;
        for (int round = 1; round <= limits.maxSteps() && answerNow < FINAL_CHANCES; round++) {
            boolean last = round == limits.maxSteps() || usage.spent(limits.tokenBudget())
                    || Duration.between(start, clock.instant()).toSeconds() >= limits.maxSeconds();
            if (last) {
                answerNow++;
            }
            if (last && round > 1) {
                messages.set(messages.size() - 1, AiMessage.user(messages.getLast().text() + "\n\n"
                        + AgentPrompts.ANSWER_NOW));
            }
            AiCompletion completion = ai.complete(s.user().username(), Feature.ASK, new AiPrompt(system, messages,
                    null, null), Map.of("agentRound", round));
            usage.add(completion, system, messages);
            messages.add(AiMessage.assistant(PromptData.cap(completion.text(), MAX_ECHOED_ANSWER)));
            JsonNode step = completion.json();
            if (step == null) {
                steps.add(new AgentStep(round, null, "INVALID", "", "the answer was not a JSON object", false));
                messages.add(AiMessage.user("Your answer was not a JSON object. Answer with exactly one JSON object: "
                        + "tool calls or the final answer."));
                repairs++;
                if (last) {
                    break;
                }
                continue;
            }
            String note = text(step.path("note"));
            if (step.path("final").isObject()) {
                JsonNode answer = step.path("final");
                if (answer.path("noAnswer").isString()) {
                    steps.add(new AgentStep(round, note, "FINAL", "", "no answer", true));
                    throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "The data catalog cannot answer this "
                            + "question: " + PromptData.cap(answer.path("noAnswer").asString(), 500));
                }
                String problem;
                try {
                    Draft draft = s.interpret(answer);
                    steps.add(new AgentStep(round, note, "FINAL", PromptData.cap(draft.title(), 80),
                            draft.clarification() != null ? "asks the user which join path" : "answer", true));
                    return new Result(draft, trace(steps, round, usage, start, "ANSWERED"), repairs);
                } catch (Invalid e) {
                    problem = e.getMessage();
                } catch (AiException e) {
                    throw e;
                } catch (ApiException e) {
                    if (!REPAIRABLE.contains(e.status())) {
                        throw e;
                    }
                    problem = RepairFeedback.describe(e, answer);
                }
                repairs++;
                lastProblem = problem;
                steps.add(new AgentStep(round, note, "FINAL", "", PromptData.cap(problem, 160), false));
                messages.add(AiMessage.user("EasyBi could not use your final answer: " + problem
                        + "\nCorrect it (use tools if you need to) and answer again."));
                continue;
            }
            List<Map<String, Object>> results = new ArrayList<>();
            List<JsonNode> actions = new ArrayList<>();
            step.path("actions").forEach(actions::add);
            if (actions.isEmpty()) {
                steps.add(new AgentStep(round, note, "INVALID", "", "neither tool calls nor a final answer", false));
                messages.add(AiMessage.user("Your answer had neither \"actions\" nor \"final\". Call tools or give "
                        + "the final answer."));
                repairs++;
                continue;
            }
            if (last) {
                steps.add(new AgentStep(round, note, actions.size() == 1 ? text(actions.getFirst().path("tool"))
                        : "TOOLS", "", "not run: no tool calls left", false));
                messages.add(AiMessage.user(AgentPrompts.ANSWER_NOW));
                repairs++;
                continue;
            }
            for (int i = 0; i < actions.size(); i++) {
                JsonNode action = actions.get(i);
                String tool = text(action.path("tool"));
                ToolResult r = i < limits.maxActionsPerStep() ? tools.call(s, tool, action.path("args"))
                        : new ToolResult(tool, "", Map.of("error", "Not run: at most " + limits.maxActionsPerStep()
                        + " tool calls per step"), "not run (too many calls in one step)", false);
                steps.add(new AgentStep(round, i == 0 ? note : null, tool, r.input(), r.outcome(), r.ok()));
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("tool", tool);
                item.put("result", r.data());
                results.add(item);
            }
            messages.add(AiMessage.user("Tool results:\n" + capped(PromptData.block("tool_results", results, json),
                    limits.maxResultChars())));
        }
        throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "The AI assistant did not reach a valid answer "
                + "within its limits; try a more specific question"
                + (lastProblem == null ? "" : ". Its last answer was not usable: " + PromptData.cap(lastProblem, 300)));
    }

    private AgentTrace trace(List<AgentStep> steps, int calls, Usage usage, Instant start, String reason) {
        return new AgentTrace(List.copyOf(steps), calls, usage.prompt, usage.completion,
                Duration.between(start, clock.instant()).toMillis(), reason);
    }

    /** A tool result block cut to {@code max} characters, saying so (the block stays readable as a whole). */
    static String capped(String block, int max) {
        if (block.length() <= max) {
            return block;
        }
        return block.substring(0, max) + "\n[cut: the results were too long; ask for fewer tables at once]";
    }

    private static String text(JsonNode node) {
        return node.isString() ? PromptData.cap(node.asString().trim(), MAX_NOTE) : null;
    }

    /**
     * Tokens spent so far: as reported, or estimated (four characters a token) when the provider reports none.
     */
    static final class Usage {
        Integer prompt;
        Integer completion;
        long total;

        void add(AiCompletion c, String system, List<AiMessage> sent) {
            Integer in = c.usage().inputTokens();
            Integer out = c.usage().outputTokens();
            if (in == null) {
                long chars = system.length() + sent.stream().mapToLong(m -> m.text().length()).sum();
                in = (int) Math.min(Integer.MAX_VALUE, chars / 4);
            } else {
                prompt = (prompt == null ? 0 : prompt) + in;
            }
            if (out == null) {
                out = c.text() == null ? 0 : c.text().length() / 4;
            } else {
                completion = (completion == null ? 0 : completion) + out;
            }
            total += in + out;
        }

        boolean spent(int budget) {
            return budget > 0 && total >= budget;
        }
    }
}
