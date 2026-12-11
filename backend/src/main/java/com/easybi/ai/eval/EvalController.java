package com.easybi.ai.eval;

import com.easybi.ai.eval.EvalApi.GoldSetSummary;
import com.easybi.ai.eval.EvalApi.RunRequest;
import com.easybi.ai.eval.EvalApi.RunView;
import com.easybi.identity.AppUser;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** The Ask accuracy eval harness: gold sets and runs; for platform and data administrators. */
@RestController
@RequestMapping("/api/ai/eval")
@PreAuthorize("hasAnyRole('PLATFORM_ADMIN', 'DATA_ADMIN')")
public class EvalController {

    private final GoldSetLoader goldSets;
    private final EvalRunService runs;

    public EvalController(GoldSetLoader goldSets, EvalRunService runs) {
        this.goldSets = goldSets;
        this.runs = runs;
    }

    @GetMapping("/gold-sets")
    public List<GoldSetSummary> goldSets() {
        return goldSets.all().values().stream().map(EvalController::summary).toList();
    }

    @GetMapping("/gold-sets/{id}")
    public GoldSet goldSet(@PathVariable String id) {
        return goldSets.get(id);
    }

    @PostMapping("/runs")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public RunView start(@AuthenticationPrincipal AppUser user, @RequestBody RunRequest body) {
        return runs.start(user, body);
    }

    @GetMapping("/runs")
    public List<RunView> list(@RequestParam(required = false) String goldSetId,
                              @RequestParam(defaultValue = "50") int limit) {
        return runs.list(goldSetId, limit);
    }

    /** A run with its per-question results. */
    @GetMapping("/runs/{id}")
    public RunView get(@PathVariable long id) {
        return runs.get(id, true);
    }

    @PostMapping("/runs/{id}/cancel")
    public RunView cancel(@AuthenticationPrincipal AppUser user, @PathVariable long id) {
        return runs.cancel(user, id);
    }

    static GoldSetSummary summary(GoldSet set) {
        Map<String, Integer> difficulties = new TreeMap<>();
        Map<String, Integer> categories = new TreeMap<>();
        for (GoldSet.Question q : set.questions()) {
            difficulties.merge(q.difficulty().name(), 1, Integer::sum);
            q.categories().forEach(c -> categories.merge(c, 1, Integer::sum));
        }
        return new GoldSetSummary(set.id(), set.version(), set.name(), set.description(), set.schema(),
                set.questions().size(), difficulties, categories);
    }
}
