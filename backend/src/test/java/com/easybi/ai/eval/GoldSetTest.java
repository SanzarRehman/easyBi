package com.easybi.ai.eval;

import com.easybi.ai.eval.EvalApi.ResultView;
import com.easybi.ai.eval.GoldSet.Difficulty;
import com.easybi.ai.eval.GoldSet.Expected;
import com.easybi.ai.eval.GoldSet.Question;
import com.easybi.common.ApiException;
import com.easybi.dataset.DatasetModel.Aggregation;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GoldSetTest {

    private static EvalProperties props(String dir) {
        return new EvalProperties(dir, null, null);
    }

    @Test
    void theBpaGoldSetIsValidSizedAndMixed() {
        GoldSet set = new GoldSetLoader(props(null)).get("bpa_final_1.v1");
        assertThat(GoldSetLoader.check(set, "bpa_final_1.v1")).isEmpty();
        assertThat(set.schema()).isEqualTo("bpa_final_1");
        assertThat(set.questions()).hasSizeBetween(50, 100);
        Map<Difficulty, Long> byDifficulty = set.questions().stream()
                .collect(Collectors.groupingBy(Question::difficulty, Collectors.counting()));
        assertThat(byDifficulty).containsOnlyKeys(Difficulty.EASY, Difficulty.MEDIUM, Difficulty.HARD);
        assertThat(byDifficulty.values()).allSatisfy(n -> assertThat(n).isGreaterThanOrEqualTo(10));
        List<String> categories = set.questions().stream().flatMap(q -> q.categories().stream()).toList();
        assertThat(categories).contains("single-table", "filter", "time-grain", "join", "multi-hop", "modifier",
                "top-n", "having", "calculated");
        assertThat(set.questions()).anySatisfy(q -> assertThat(q.expected().tables()).hasSizeGreaterThanOrEqualTo(3));
    }

    @Test
    void theTestGoldSetIsOnTheClasspathToo() {
        Map<String, GoldSet> all = new GoldSetLoader(props(null)).all();
        assertThat(all).containsKeys("bpa_final_1.v1", "fixture_sales.v1");
        assertThatThrownBy(() -> new GoldSetLoader(props(null)).get("nope")).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> new GoldSetLoader(props(null)).get(null)).isInstanceOf(ApiException.class);
    }

    @Test
    void extraGoldSetsAreReadFromTheDirectoryAndBrokenOnesSkipped(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("mine.v2.json"), """
                {"id": "mine.v2", "version": 2, "name": "Mine", "schema": "s",
                 "questions": [{"id": "q1", "question": "How many orders?", "difficulty": "EASY",
                   "expected": {"tables": ["orders"], "measures": [{"aggregation": "COUNT"}]}, "extra": 1}]}""");
        Files.writeString(dir.resolve("wrong_id.v1.json"), """
                {"id": "other.v1", "version": 1, "questions": [{"id": "q1", "question": "x", "difficulty": "EASY",
                  "expected": {"tables": ["t"], "measures": [{"aggregation": "COUNT"}]}}]}""");
        Files.writeString(dir.resolve("broken.json"), "{not json");
        Files.writeString(dir.resolve("notes.txt"), "ignored");
        Map<String, GoldSet> all = new GoldSetLoader(props(dir.toString())).all();
        assertThat(all).containsKey("mine.v2").doesNotContainKeys("wrong_id.v1", "other.v1", "broken");
        assertThat(all.get("mine.v2").questions().getFirst().expected().measures().getFirst().column()).isNull();
        // a missing directory is ignored
        assertThat(new GoldSetLoader(props(dir.resolve("missing").toString())).all()).containsKey("bpa_final_1.v1");
    }

    @Test
    void checkReportsEveryKindOfProblem() {
        Expected noTables = new Expected(List.of(), null, null, null, null, null, null);
        Expected bad = new Expected(List.of("t"), List.of(new GoldSet.Dimension("nodot", null)),
                List.of(new GoldSet.Measure("t.a", null, null)), List.of(new GoldSet.Filter("t.b", null, null)),
                List.of(new GoldSet.Having(null, Aggregation.COUNT, null, List.of("1"))),
                new GoldSet.TopN(0, null, null), null);
        Expected empty = new Expected(List.of("t"), null, null, null, null, null, null);
        GoldSet set = new GoldSet("Bad Id", 0, null, null, null, List.of(
                new Question("q1", " ", null, null, noTables, null),
                new Question("q1", "ok?", Difficulty.EASY, null, bad, null),
                new Question("q3", "ok?", Difficulty.EASY, null, empty, null)));
        List<String> problems = GoldSetLoader.check(set, null);
        assertThat(String.join("\n", problems)).contains("id must match", "version must be", "unique",
                "1-1000 characters", "difficulty is required", "expected.tables is required", "table.column (nodot)",
                "needs an aggregation", "needs an operator", "topN.n", "at least one dimension");
        assertThat(GoldSetLoader.check(new GoldSet("a.v1", 1, null, null, null, null), "b.v1"))
                .anySatisfy(p -> assertThat(p).contains("differs from the file name"))
                .anySatisfy(p -> assertThat(p).contains("between 1 and"));
    }

    @Test
    void questionsAreSelectedByIdAndLimit() {
        GoldSet set = new GoldSetLoader(props(null)).get("fixture_sales.v1");
        assertThat(EvalRunService.select(set, new EvalRunService.Options(List.of(), null, 10, true, false)))
                .hasSize(set.questions().size());
        assertThat(EvalRunService.select(set, new EvalRunService.Options(List.of("f2", "f5", "zz"), null, 10, true,
                false))).extracting(Question::id).containsExactly("f2", "f5");
        assertThat(EvalRunService.select(set, new EvalRunService.Options(List.of(), 3, 10, true, false))).hasSize(3);
        assertThat(new EvalRunService.Options(List.of("f1"), 2, 5, false, true).describe())
                .containsEntry("questionIds", List.of("f1")).containsEntry("limit", 2).containsEntry("k", 5)
                .containsEntry("execute", false).containsEntry("strictSchema", true);
        assertThat(new EvalRunService.Options(List.of(), null, 5, true, false).describe())
                .doesNotContainKeys("questionIds", "limit");
    }

    private static ResultView result(String id, String difficulty, List<String> categories, String outcome,
                                     Double recallAtK, Double tableRecall, Double definition, boolean exact,
                                     boolean executed, Boolean ok, Boolean match) {
        return new ResultView(0, id, "q", difficulty, categories, outcome, List.of(), recallAtK, tableRecall,
                definition, exact, executed, ok, match, 0, 1L, Map.of(), null, null);
    }

    @Test
    void metricsAddUpOverallPerDifficultyAndPerCategory() {
        List<ResultView> results = List.of(
                result("a", "EASY", List.of("count"), "ANSWERED", 1.0, 1.0, 1.0, true, true, true, true),
                result("b", "EASY", List.of("count", "filter"), "ANSWERED", 0.5, 0.5, 0.5, false, true, false, null),
                result("c", "HARD", List.of("join"), "CLARIFICATION", 1.0, null, null, false, false, null, null),
                result("d", "HARD", List.of("join"), "NO_ANSWER", null, null, null, false, false, null, null),
                result("e", "MEDIUM", List.of(), "ERROR", 0.0, null, null, false, false, null, null));
        List<Question> questions = List.of(
                new Question("a", "q", Difficulty.EASY, null, null,
                        new GoldSet.ExpectedResult(1, null, null, null, null, null)),
                new Question("b", "q", Difficulty.EASY, null, null,
                        new GoldSet.ExpectedResult(1, null, null, null, null, null)));
        Map<String, Object> m = EvalRunService.metrics(results, questions);
        assertThat(m).containsEntry("questions", 5).containsEntry("answered", 2L).containsEntry("clarifications", 1L)
                .containsEntry("noAnswer", 1L).containsEntry("errors", 1L).containsEntry("meanRecallAtK", 0.625)
                .containsEntry("meanTableRecall", 0.3).containsEntry("meanDefinitionScore", 0.3)
                .containsEntry("exactMatchRate", 0.2).containsEntry("executed", 2L)
                .containsEntry("executionSuccessRate", 0.5).containsEntry("resultMatchRate", 1.0)
                .containsEntry("resultChecks", 2L);
        @SuppressWarnings("unchecked")
        Map<String, Map<String, Object>> byDifficulty = (Map<String, Map<String, Object>>) m.get("byDifficulty");
        assertThat(byDifficulty).containsOnlyKeys("EASY", "HARD", "MEDIUM");
        assertThat(byDifficulty.get("EASY")).containsEntry("meanDefinitionScore", 0.75);
        assertThat(byDifficulty.get("HARD")).containsEntry("executionSuccessRate", null)
                .containsEntry("meanRecallAtK", 1.0);
        @SuppressWarnings("unchecked")
        Map<String, Map<String, Object>> byCategory = (Map<String, Map<String, Object>>) m.get("byCategory");
        assertThat(byCategory).containsOnlyKeys("count", "filter", "join");
        assertThat(byCategory.get("count")).containsEntry("questions", 2);

        Map<String, Object> none = EvalRunService.summary(List.of());
        assertThat(none).containsEntry("questions", 0).containsEntry("exactMatchRate", 0.0)
                .containsEntry("meanRecallAtK", null).containsEntry("meanDefinitionScore", null);
    }
}
