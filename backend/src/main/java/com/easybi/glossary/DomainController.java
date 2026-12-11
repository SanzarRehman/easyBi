package com.easybi.glossary;

import com.easybi.glossary.GlossaryApi.DomainRequest;
import com.easybi.glossary.GlossaryApi.DomainView;
import com.easybi.identity.AppUser;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Business domains (SEM-01): read by catalog readers, managed by stewards and administrators. */
@RestController
@RequestMapping("/api/glossary/domains")
@PreAuthorize(GlossaryRoles.READERS)
public class DomainController {

    private final DomainService domains;

    public DomainController(DomainService domains) {
        this.domains = domains;
    }

    @GetMapping
    public List<DomainView> list() {
        return domains.list();
    }

    @GetMapping("/{id}")
    public DomainView get(@PathVariable long id) {
        return domains.get(id);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize(GlossaryRoles.STEWARDS)
    public DomainView create(@AuthenticationPrincipal AppUser user, @RequestBody DomainRequest body) {
        return domains.create(user, body);
    }

    @PutMapping("/{id}")
    @PreAuthorize(GlossaryRoles.STEWARDS)
    public DomainView update(@AuthenticationPrincipal AppUser user, @PathVariable long id,
                             @RequestBody DomainRequest body) {
        return domains.update(user, id, body);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize(GlossaryRoles.STEWARDS)
    public void delete(@AuthenticationPrincipal AppUser user, @PathVariable long id) {
        domains.delete(user, id);
    }
}
