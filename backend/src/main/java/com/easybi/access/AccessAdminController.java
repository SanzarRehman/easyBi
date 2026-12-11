package com.easybi.access;

import com.easybi.access.AccessAttributeService.Attribute;
import com.easybi.access.AccessAttributeService.AttributeRequest;
import com.easybi.access.AccessPlanner.TableAccessPlan;
import com.easybi.access.AccessPolicyService.ColumnPolicy;
import com.easybi.access.AccessPolicyService.ColumnPolicyRequest;
import com.easybi.access.AccessPolicyService.RowPolicy;
import com.easybi.access.AccessPolicyService.RowPolicyRequest;
import com.easybi.common.ApiException;
import com.easybi.identity.AppUser;
import com.easybi.identity.UserRepository;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Configuration of data access: attributes, row policies, column policies, and "what would this user see". */
@RestController
@RequestMapping("/api/access")
@PreAuthorize("hasAnyRole('PLATFORM_ADMIN', 'DATA_ADMIN')")
public class AccessAdminController {

    private final AccessAttributeService attributes;
    private final AccessPolicyService policies;
    private final AccessPlanner planner;
    private final UserRepository users;

    public AccessAdminController(AccessAttributeService attributes, AccessPolicyService policies,
                                 AccessPlanner planner, UserRepository users) {
        this.attributes = attributes;
        this.policies = policies;
        this.planner = planner;
        this.users = users;
    }

    public record ValuesRequest(@NotNull List<String> values) {
    }

    /** Body of the enable/disable toggle: only {@code enabled} is read. */
    public record EnabledRequest(Boolean enabled) {
    }

    public record UserValues(long userId, String username, Map<Long, List<String>> valuesByAttribute) {
    }

    // ---- attributes -------------------------------------------------------------------------------------------

    @GetMapping("/attributes")
    public List<Attribute> attributes() {
        return attributes.list();
    }

    @PostMapping("/attributes")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Long> createAttribute(@AuthenticationPrincipal AppUser actor,
                                             @RequestBody AttributeRequest body) {
        return Map.of("id", attributes.create(actor.username(), body));
    }

    @PutMapping("/attributes/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void updateAttribute(@AuthenticationPrincipal AppUser actor, @PathVariable long id,
                                @RequestBody AttributeRequest body) {
        attributes.update(actor.username(), id, body);
    }

    @DeleteMapping("/attributes/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteAttribute(@AuthenticationPrincipal AppUser actor, @PathVariable long id) {
        attributes.delete(actor.username(), id);
    }

    // ---- user values ------------------------------------------------------------------------------------------

    /** A user's resolved values for every attribute, whichever source they come from. */
    @GetMapping("/users/{userId}/values")
    public UserValues userValues(@PathVariable long userId) {
        AppUser user = user(userId);
        return new UserValues(userId, user.username(), attributes.valuesFor(userId));
    }

    @PutMapping("/users/{userId}/values/{attributeId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void setUserValues(@AuthenticationPrincipal AppUser actor, @PathVariable long userId,
                              @PathVariable long attributeId, @RequestBody ValuesRequest body) {
        attributes.setManualValues(actor.username(), userId, attributeId, body.values());
    }

    // ---- row policies -----------------------------------------------------------------------------------------

    @GetMapping("/row-policies")
    public List<RowPolicy> rowPolicies(@RequestParam(required = false) Long tableId) {
        return policies.rowPolicies(tableId);
    }

    @PostMapping("/row-policies")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Long> createRowPolicy(@AuthenticationPrincipal AppUser actor,
                                             @RequestBody RowPolicyRequest body) {
        return Map.of("id", policies.createRowPolicy(actor.username(), body));
    }

    @PutMapping("/row-policies/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void updateRowPolicy(@AuthenticationPrincipal AppUser actor, @PathVariable long id,
                                @RequestBody RowPolicyRequest body) {
        policies.updateRowPolicy(actor.username(), id, body);
    }

    /** Turns a row policy on or off without resending (and so without resetting) the rest of it. */
    @PatchMapping("/row-policies/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void toggleRowPolicy(@AuthenticationPrincipal AppUser actor, @PathVariable long id,
                                @RequestBody EnabledRequest body) {
        policies.setRowPolicyEnabled(actor.username(), id, body.enabled());
    }

    @DeleteMapping("/row-policies/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteRowPolicy(@AuthenticationPrincipal AppUser actor, @PathVariable long id) {
        policies.deleteRowPolicy(actor.username(), id);
    }

    // ---- column policies --------------------------------------------------------------------------------------

    @GetMapping("/column-policies")
    public List<ColumnPolicy> columnPolicies(@RequestParam(required = false) Long tableId) {
        return policies.columnPolicies(tableId);
    }

    @PostMapping("/column-policies")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Long> createColumnPolicy(@AuthenticationPrincipal AppUser actor,
                                                @RequestBody ColumnPolicyRequest body) {
        return Map.of("id", policies.createColumnPolicy(actor.username(), body));
    }

    @PutMapping("/column-policies/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void updateColumnPolicy(@AuthenticationPrincipal AppUser actor, @PathVariable long id,
                                   @RequestBody ColumnPolicyRequest body) {
        policies.updateColumnPolicy(actor.username(), id, body);
    }

    /** Turns a column policy on or off without resending (and so without resetting) the rest of it. */
    @PatchMapping("/column-policies/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void toggleColumnPolicy(@AuthenticationPrincipal AppUser actor, @PathVariable long id,
                                   @RequestBody EnabledRequest body) {
        policies.setColumnPolicyEnabled(actor.username(), id, body.enabled());
    }

    @DeleteMapping("/column-policies/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteColumnPolicy(@AuthenticationPrincipal AppUser actor, @PathVariable long id) {
        policies.deleteColumnPolicy(actor.username(), id);
    }

    // ---- verification -----------------------------------------------------------------------------------------

    /** What a given user would see of a table: lets administrators check policies before users hit them. */
    @GetMapping("/effective")
    public TableAccessPlan effective(@RequestParam long userId, @RequestParam long tableId) {
        return planner.plan(user(userId), tableId);
    }

    private AppUser user(long userId) {
        return users.findById(userId).map(UserRepository.UserRow::user)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "User not found"));
    }
}
