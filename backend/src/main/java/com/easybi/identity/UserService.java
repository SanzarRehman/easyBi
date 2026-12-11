package com.easybi.identity;

import com.easybi.audit.AuditService;
import com.easybi.common.ApiException;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

/** User administration (IAM-01..03) and the user lookup Spring Security authenticates against. */
@Service
public class UserService implements UserDetailsService {

    static final int MIN_PASSWORD_LENGTH = 12;
    private static final Pattern USERNAME = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._@-]{1,99}");

    private final UserRepository users;
    private final PasswordEncoder passwordEncoder;
    private final AuditService audit;

    public UserService(UserRepository users, PasswordEncoder passwordEncoder, AuditService audit) {
        this.users = users;
        this.passwordEncoder = passwordEncoder;
        this.audit = audit;
    }

    @Override
    public AppUser loadUserByUsername(String username) {
        // Users who sign in through the identity provider have no local password and cannot use local sign-in.
        return users.findByUsername(username).filter(u -> u.passwordHash() != null)
                .orElseThrow(() -> new UsernameNotFoundException("Unknown user"));
    }

    public long createUser(String actor, String username, String displayName, String password, Set<Role> roles) {
        if (username == null || !USERNAME.matcher(username).matches()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Username must be 2-100 letters, digits or . _ @ -");
        }
        validatePassword(password);
        if (roles == null || roles.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "A user needs at least one role");
        }
        if (users.existsByUsername(username)) {
            throw new ApiException(HttpStatus.CONFLICT, "A user with that username already exists");
        }
        String name = displayName == null || displayName.isBlank() ? username : displayName.trim();
        long id = users.create(username, name, passwordEncoder.encode(password), roles);
        audit.record(actor, "USER_CREATED", "USER", id, Map.of("username", username, "roles", roles));
        return id;
    }

    public void changeRoles(AppUser actor, long userId, Set<Role> roles) {
        if (roles == null || roles.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "A user needs at least one role");
        }
        AppUser target = existing(userId);
        if (actor.id() == userId && target.hasRole(Role.PLATFORM_ADMIN) && !roles.contains(Role.PLATFORM_ADMIN)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "You cannot remove your own administrator role");
        }
        users.replaceRoles(userId, roles);
        audit.record(actor.username(), "USER_ROLES_CHANGED", "USER", userId,
                Map.of("username", target.username(), "from", target.roles(), "to", roles));
    }

    public void setEnabled(AppUser actor, long userId, boolean enabled) {
        AppUser target = existing(userId);
        if (actor.id() == userId && !enabled) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "You cannot disable your own account");
        }
        users.setEnabled(userId, enabled);
        audit.record(actor.username(), enabled ? "USER_ENABLED" : "USER_DISABLED", "USER", userId,
                Map.of("username", target.username()));
    }

    public void resetPassword(AppUser actor, long userId, String newPassword) {
        AppUser target = existing(userId);
        validatePassword(newPassword);
        users.setPasswordHash(userId, passwordEncoder.encode(newPassword));
        audit.record(actor.username(), "USER_PASSWORD_RESET", "USER", userId, Map.of("username", target.username()));
    }

    private AppUser existing(long userId) {
        return users.findById(userId).map(UserRepository.UserRow::user)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "User not found"));
    }

    static void validatePassword(String password) {
        if (password == null || password.length() < MIN_PASSWORD_LENGTH) {
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "Password must be at least " + MIN_PASSWORD_LENGTH + " characters");
        }
        if (password.length() > 128) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Password must be at most 128 characters");
        }
    }
}
