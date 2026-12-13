package com.easybi.ai.dashboard;

import com.easybi.ai.dashboard.DashboardAiApi.BuildRequest;
import com.easybi.ai.dashboard.DashboardAiApi.BuildView;
import com.easybi.ai.dashboard.DashboardAiApi.Plan;
import com.easybi.ai.dashboard.DashboardAiApi.PlanRequest;
import com.easybi.identity.AppUser;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Build a dashboard from one request: plan it (one AI call), let the user review the plan, then build it in the
 * background (each chart asked and saved as a report) and lay out the dashboard. Workspace contributors and admins.
 */
@RestController
@RequestMapping("/api/ai/dashboards")
public class DashboardAiController {

    private final DashboardPlanner planner;
    private final DashboardBuildService builds;

    public DashboardAiController(DashboardPlanner planner, DashboardBuildService builds) {
        this.planner = planner;
        this.builds = builds;
    }

    @PostMapping("/plan")
    public Plan plan(@AuthenticationPrincipal AppUser user, @RequestBody PlanRequest body) {
        return planner.plan(user, body);
    }

    @PostMapping("/builds")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public BuildView build(@AuthenticationPrincipal AppUser user, @RequestBody BuildRequest body) {
        return builds.start(user, body);
    }

    /** The caller's recent builds (running first), without their charts. */
    @GetMapping("/builds")
    public List<BuildView> list(@AuthenticationPrincipal AppUser user,
                                @RequestParam(defaultValue = "10") int limit) {
        return builds.list(user, limit);
    }

    @GetMapping("/builds/{id}")
    public BuildView get(@AuthenticationPrincipal AppUser user, @PathVariable long id) {
        return builds.get(user, id);
    }

    @PostMapping("/builds/{id}/cancel")
    public BuildView cancel(@AuthenticationPrincipal AppUser user, @PathVariable long id) {
        return builds.cancel(user, id);
    }

    @PostMapping("/builds/{id}/charts/{ordinal}/retry")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public BuildView retry(@AuthenticationPrincipal AppUser user, @PathVariable long id, @PathVariable int ordinal) {
        return builds.retry(user, id, ordinal);
    }
}
