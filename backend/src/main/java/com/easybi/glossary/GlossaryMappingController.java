package com.easybi.glossary;

import com.easybi.glossary.GlossaryApi.TargetType;
import com.easybi.glossary.GlossaryApi.TermForObject;
import com.easybi.identity.AppUser;
import java.util.List;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Reverse lookup: the terms that describe a table, column, dataset or dataset field (term chips). */
@RestController
@RequestMapping("/api/glossary/mappings")
@PreAuthorize(GlossaryRoles.READERS)
public class GlossaryMappingController {

    private final MappingService mappings;

    public GlossaryMappingController(MappingService mappings) {
        this.mappings = mappings;
    }

    @GetMapping
    public List<TermForObject> termsFor(@AuthenticationPrincipal AppUser user, @RequestParam TargetType type,
                                        @RequestParam long id, @RequestParam(required = false) String field) {
        return mappings.termsFor(user, type, id, field);
    }
}
