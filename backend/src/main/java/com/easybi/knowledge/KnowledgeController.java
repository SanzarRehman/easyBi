package com.easybi.knowledge;

import com.easybi.graph.relationship.RelationshipModel.Relationship;
import com.easybi.identity.AppUser;
import com.easybi.knowledge.KnowledgeApi.AiUseRequest;
import com.easybi.knowledge.KnowledgeApi.Ambiguity;
import com.easybi.knowledge.KnowledgeApi.JoinCheckRequest;
import com.easybi.knowledge.KnowledgeApi.JoinCheckView;
import com.easybi.knowledge.KnowledgeApi.JoinPreference;
import com.easybi.knowledge.KnowledgeApi.PreferPath;
import com.easybi.knowledge.KnowledgeApi.ApplyName;
import com.easybi.knowledge.KnowledgeApi.ApplyResult;
import com.easybi.knowledge.KnowledgeApi.ColumnNamePage;
import com.easybi.knowledge.KnowledgeApi.DecideRequest;
import com.easybi.knowledge.KnowledgeApi.DecideResult;
import com.easybi.knowledge.KnowledgeApi.InboxPage;
import com.easybi.knowledge.KnowledgeApi.InboxType;
import com.easybi.knowledge.KnowledgeApi.Readiness;
import com.easybi.knowledge.KnowledgeApi.TypedJoin;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * The knowledge preparation workspace. Data stewards and administrators may see readiness, the inbox and column
 * names, and type joins (as on the relationship registry); approving AI descriptions in bulk, giving column names a
 * meaning and choosing what the AI may use are for data and platform administrators, as on the description API.
 */
@RestController
@RequestMapping("/api/knowledge")
@PreAuthorize(KnowledgeController.STEWARDS)
public class KnowledgeController {

    public static final String STEWARDS = "hasAnyRole('PLATFORM_ADMIN', 'DATA_ADMIN', 'DATA_STEWARD')";
    public static final String ADMINS = "hasAnyRole('PLATFORM_ADMIN', 'DATA_ADMIN')";

    private final KnowledgeService knowledge;
    private final JoinCheckService checks;
    private final JoinPreferenceService preferences;

    public KnowledgeController(KnowledgeService knowledge, JoinCheckService checks,
                               JoinPreferenceService preferences) {
        this.knowledge = knowledge;
        this.checks = checks;
        this.preferences = preferences;
    }

    @GetMapping("/readiness")
    public List<Readiness> readiness(@RequestParam(required = false) Long schemaId) {
        return knowledge.readiness(schemaId);
    }

    @GetMapping("/inbox")
    public InboxPage inbox(@RequestParam(required = false) Long schemaId,
                           @RequestParam(defaultValue = "DESCRIPTION") InboxType type,
                           @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "50") int size) {
        return knowledge.inbox(schemaId, type, page, size);
    }

    @PostMapping("/inbox/decide")
    @PreAuthorize(ADMINS)
    public DecideResult decide(@AuthenticationPrincipal AppUser user, @RequestBody DecideRequest body) {
        return knowledge.decide(user, body);
    }

    @GetMapping("/column-names")
    public ColumnNamePage columnNames(@RequestParam long schemaId, @RequestParam(required = false) String q,
                                      @RequestParam(defaultValue = "2") int minTables,
                                      @RequestParam(defaultValue = "0") int page,
                                      @RequestParam(defaultValue = "50") int size) {
        return knowledge.columnNames(schemaId, q, minTables, page, size);
    }

    @PostMapping("/column-names/apply")
    @PreAuthorize(ADMINS)
    public ApplyResult applyName(@AuthenticationPrincipal AppUser user, @RequestBody ApplyName body) {
        return knowledge.applyName(user, body);
    }

    @PutMapping("/schemas/{schemaId}/ai-use")
    @PreAuthorize(ADMINS)
    public Readiness setAiUse(@AuthenticationPrincipal AppUser user, @PathVariable long schemaId,
                              @RequestBody AiUseRequest body) {
        return knowledge.setAiUse(user, schemaId, body);
    }

    @PostMapping("/joins")
    @ResponseStatus(HttpStatus.CREATED)
    public Relationship typedJoin(@AuthenticationPrincipal AppUser user, @RequestBody TypedJoin body) {
        return knowledge.typedJoin(user, body);
    }

    // ---- Join checks (they read source data: administrators start them) -------------------------------------------

    @PostMapping("/join-checks")
    @PreAuthorize(ADMINS)
    @ResponseStatus(HttpStatus.ACCEPTED)
    public JoinCheckView startJoinCheck(@AuthenticationPrincipal AppUser user, @RequestBody JoinCheckRequest body) {
        return checks.start(user, body == null ? null : body.schemaId());
    }

    @GetMapping("/join-checks")
    public List<JoinCheckView> joinChecks(@RequestParam(required = false) Long schemaId,
                                          @RequestParam(defaultValue = "10") int limit) {
        return checks.jobs(schemaId, limit);
    }

    @GetMapping("/join-checks/{id}")
    public JoinCheckView joinCheck(@PathVariable long id) {
        return checks.job(id);
    }

    // ---- Preferred join paths -------------------------------------------------------------------------------------

    @GetMapping("/join-ambiguities")
    public List<Ambiguity> joinAmbiguities(@RequestParam(required = false) Long schemaId) {
        return preferences.ambiguities(schemaId, 500);
    }

    @GetMapping("/join-preferences")
    public List<JoinPreference> joinPreferences(@RequestParam(required = false) Long schemaId) {
        return preferences.list(schemaId);
    }

    @PostMapping("/join-preferences")
    @ResponseStatus(HttpStatus.CREATED)
    public JoinPreference prefer(@AuthenticationPrincipal AppUser user, @RequestBody PreferPath body) {
        return preferences.prefer(user, body);
    }

    @DeleteMapping("/join-preferences/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void removePreference(@AuthenticationPrincipal AppUser user, @PathVariable long id) {
        preferences.delete(user, id);
    }
}
