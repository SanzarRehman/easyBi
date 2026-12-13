package com.easybi.setup;

import com.easybi.identity.AppUser;
import com.easybi.knowledge.KnowledgeController;
import com.easybi.setup.SetupApi.Overview;
import com.easybi.setup.SetupApi.Status;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The guided "Set up data" flow (read only): where each connection and schema stands on the way from connected to
 * ready for questions. For data stewards and administrators, like the Knowledge page; the actions it links to keep
 * their own role checks (scans and preparing are for administrators).
 */
@RestController
@RequestMapping("/api/setup")
@PreAuthorize(KnowledgeController.STEWARDS)
public class SetupController {

    private final SetupService setup;

    public SetupController(SetupService setup) {
        this.setup = setup;
    }

    @GetMapping("/connections")
    public Overview connections(@AuthenticationPrincipal AppUser user) {
        return setup.overview(user);
    }

    @GetMapping("/status")
    public Status status(@AuthenticationPrincipal AppUser user, @RequestParam long connection,
                         @RequestParam(required = false) Long schema) {
        return setup.status(user, connection, schema);
    }
}
