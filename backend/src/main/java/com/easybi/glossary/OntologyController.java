package com.easybi.glossary;

import com.easybi.glossary.OntologyService.RelationRequest;
import com.easybi.glossary.OntologyService.Rule;
import com.easybi.glossary.OntologyService.RuleCheck;
import com.easybi.glossary.OntologyService.RuleRequest;
import com.easybi.glossary.OntologyService.TermOntology;
import com.easybi.glossary.OntologyService.TermRelation;
import com.easybi.identity.AppUser;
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

/** A term's kind, rule and relations (glossary readers read; stewards write). */
@RestController
@RequestMapping("/api/glossary")
@PreAuthorize(GlossaryRoles.READERS)
public class OntologyController {

    private final OntologyService ontology;

    public OntologyController(OntologyService ontology) {
        this.ontology = ontology;
    }

    @GetMapping("/terms/{id}/ontology")
    public TermOntology ontology(@PathVariable long id) {
        return ontology.of(id);
    }

    @PutMapping("/terms/{id}/rule")
    @PreAuthorize(GlossaryRoles.STEWARDS)
    public Rule saveRule(@AuthenticationPrincipal AppUser user, @PathVariable long id, @RequestBody RuleRequest body) {
        return ontology.saveRule(user, id, body);
    }

    @DeleteMapping("/terms/{id}/rule")
    @PreAuthorize(GlossaryRoles.STEWARDS)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteRule(@AuthenticationPrincipal AppUser user, @PathVariable long id) {
        ontology.deleteRule(user, id);
    }

    @PostMapping("/rules/check")
    @PreAuthorize(GlossaryRoles.STEWARDS)
    public RuleCheck check(@RequestBody RuleRequest body) {
        return ontology.checkOnly(body);
    }

    @PostMapping("/terms/{id}/relations")
    @PreAuthorize(GlossaryRoles.STEWARDS)
    @ResponseStatus(HttpStatus.CREATED)
    public TermRelation relate(@AuthenticationPrincipal AppUser user, @PathVariable long id,
                               @RequestBody RelationRequest body) {
        return ontology.relate(user, id, body);
    }

    @DeleteMapping("/relations/{relationId}")
    @PreAuthorize(GlossaryRoles.STEWARDS)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void unrelate(@AuthenticationPrincipal AppUser user, @PathVariable long relationId) {
        ontology.unrelate(user, relationId);
    }
}
