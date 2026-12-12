package com.easybi.ai.eval;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

/** Request and response shapes of {@code /api/ai/eval}. */
public final class EvalApi {

    private EvalApi() {
    }

    /**
     * Starts a run.
     *
     * @param goldSetId    e.g. {@code bpa_final_1.v1}
     * @param workspaceId  the workspace the questions are asked in (its datasets are offered first, as in Ask)
     * @param questionIds  only these questions (default: all)
     * @param limit        at most this many questions (default: all)
     * @param k            retrieval depth for table recall@k (default 10, at most 80)
     * @param execute      run each drafted query and check the result (default true)
     * @param strictSchema compare tables and columns with their schema (default false: copies of the schema count)
     * @param agent        let the Ask agent propose datasets (true) or the single-pass proposal (false); default: as
     *                     configured ({@code easybi.ai.agent.enabled})
     * @param examples     show the model verified examples, as interactive Ask does (default false: an example made
     *                     from a gold question would answer it)
     */
    public record RunRequest(String goldSetId, Long workspaceId, List<String> questionIds, Integer limit, Integer k,
                             Boolean execute, Boolean strictSchema, Boolean agent, Boolean examples) {

        public RunRequest(String goldSetId, Long workspaceId, List<String> questionIds, Integer limit, Integer k,
                          Boolean execute, Boolean strictSchema, Boolean agent) {
            this(goldSetId, workspaceId, questionIds, limit, k, execute, strictSchema, agent, null);
        }

        public RunRequest(String goldSetId, Long workspaceId, List<String> questionIds, Integer limit, Integer k,
                          Boolean execute, Boolean strictSchema) {
            this(goldSetId, workspaceId, questionIds, limit, k, execute, strictSchema, null, null);
        }
    }

    /** A gold set without its questions, with how many there are per difficulty and category. */
    public record GoldSetSummary(String id, int version, String name, String description, String schema,
                                 int questions, Map<String, Integer> difficulties, Map<String, Integer> categories) {
    }

    /**
     * A run. {@code metrics} (null while running): questions, answered, clarifications, noAnswer, errors,
     * meanRecallAtK, meanTableRecall, meanDefinitionScore, exactMatchRate, executed, executionSuccessRate,
     * resultChecks, resultMatchRate, and the same per difficulty ({@code byDifficulty}) and category
     * ({@code byCategory}). {@code results} only in the detail view.
     */
    public record RunView(long id, String goldSetId, int goldSetVersion, String status, Long workspaceId,
                          String triggeredBy, String provider, String model, String embeddingModel,
                          String promptVersion, Map<String, Object> options, Map<String, Object> retrievalConfig,
                          int total, int processed, Map<String, Object> metrics, OffsetDateTime startedAt,
                          OffsetDateTime finishedAt, String lastError, List<ResultView> results) {
    }

    /**
     * One question of a run. {@code outcome}: ANSWERED, CLARIFICATION (Ask asked back), NO_ANSWER (no dataset or
     * table fits) or ERROR. {@code components}: per part of the definition {expected, drafted, matched, f1}.
     * {@code draft}: the dataset id or proposal and query Ask returned.
     */
    public record ResultView(int ordinal, String questionId, String question, String difficulty,
                             List<String> categories, String outcome, List<String> retrievedTables, Double recallAtK,
                             Double tableRecall, Double definitionScore, boolean exactMatch, boolean executed,
                             Boolean executionOk, Boolean resultMatch, Integer repairRounds, Long millis,
                             Map<String, Object> components, Object draft, String error) {
    }
}
