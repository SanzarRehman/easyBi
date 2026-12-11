package com.easybi.identity;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import com.easybi.common.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** User administration, for platform administrators only. */
@RestController
@RequestMapping("/api/admin/users")
@PreAuthorize("hasRole('PLATFORM_ADMIN')")
public class UserAdminController {

    private final UserRepository users;
    private final UserService userService;
    private final AuthProperties auth;

    public UserAdminController(UserRepository users, UserService userService, AuthProperties auth) {
        this.users = users;
        this.userService = userService;
        this.auth = auth;
    }

    /** With Keycloak, accounts, passwords and roles are managed there; EasyBi can only enable or disable users. */
    private void requireLocalAccounts() {
        if (auth.isOidc()) {
            throw new ApiException(HttpStatus.CONFLICT, "Users, passwords and roles are managed in Keycloak");
        }
    }

    public record UserView(long id, String username, String displayName, boolean enabled, Set<Role> roles,
                           OffsetDateTime createdAt) {
    }

    public record CreateUserRequest(@NotBlank @Size(max = 100) String username, @Size(max = 200) String displayName,
                                    @NotBlank @Size(max = 128) String password, @NotEmpty Set<Role> roles) {
    }

    public record RolesRequest(@NotEmpty Set<Role> roles) {
    }

    public record EnabledRequest(@NotNull Boolean enabled) {
    }

    public record PasswordRequest(@NotBlank @Size(max = 128) String password) {
    }

    @GetMapping
    public List<UserView> list() {
        return users.findAll().stream().map(r -> new UserView(r.user().id(), r.user().username(),
                r.user().displayName(), r.user().enabled(), r.user().roles(), r.createdAt())).toList();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Long> create(@AuthenticationPrincipal AppUser actor, @Valid @RequestBody CreateUserRequest body) {
        requireLocalAccounts();
        long id = userService.createUser(actor.username(), body.username(), body.displayName(), body.password(),
                body.roles());
        return Map.of("id", id);
    }

    @PutMapping("/{id}/roles")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void roles(@AuthenticationPrincipal AppUser actor, @PathVariable long id,
                      @Valid @RequestBody RolesRequest body) {
        requireLocalAccounts();
        userService.changeRoles(actor, id, body.roles());
    }

    @PutMapping("/{id}/enabled")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void enabled(@AuthenticationPrincipal AppUser actor, @PathVariable long id,
                        @Valid @RequestBody EnabledRequest body) {
        userService.setEnabled(actor, id, body.enabled());
    }

    @PutMapping("/{id}/password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void password(@AuthenticationPrincipal AppUser actor, @PathVariable long id,
                         @Valid @RequestBody PasswordRequest body) {
        requireLocalAccounts();
        userService.resetPassword(actor, id, body.password());
    }
}
