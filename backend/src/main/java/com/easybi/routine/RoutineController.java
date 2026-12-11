package com.easybi.routine;

import com.easybi.identity.AppUser;
import com.easybi.routine.RoutineApi.RoutineRequest;
import com.easybi.routine.RoutineApi.RoutineView;
import com.easybi.routine.RoutineApi.RunView;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** The caller's own routines (everyone else gets 404). */
@RestController
@RequestMapping("/api/routines")
public class RoutineController {

    private final RoutineService routines;

    public RoutineController(RoutineService routines) {
        this.routines = routines;
    }

    @GetMapping
    public List<RoutineView> list(@AuthenticationPrincipal AppUser user) {
        return routines.list(user);
    }

    @GetMapping("/{id}")
    public RoutineView get(@AuthenticationPrincipal AppUser user, @PathVariable long id) {
        return routines.get(user, id);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public RoutineView create(@AuthenticationPrincipal AppUser user, @RequestBody RoutineRequest body) {
        return routines.create(user, body);
    }

    @PutMapping("/{id}")
    public RoutineView update(@AuthenticationPrincipal AppUser user, @PathVariable long id,
                              @RequestBody RoutineRequest body) {
        return routines.update(user, id, body);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@AuthenticationPrincipal AppUser user, @PathVariable long id) {
        routines.delete(user, id);
    }

    @PostMapping("/{id}/run")
    public RunView run(@AuthenticationPrincipal AppUser user, @PathVariable long id) {
        return routines.runNow(user, id);
    }

    @GetMapping("/{id}/runs")
    public List<RunView> runs(@AuthenticationPrincipal AppUser user, @PathVariable long id,
                              @RequestParam(defaultValue = "50") int limit) {
        return routines.runs(user, id, limit);
    }
}
