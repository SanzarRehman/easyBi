package com.easybi.identity;

import java.io.Serial;
import java.util.Collection;
import java.util.Set;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

/** The signed-in user as held in the security context (and the HTTP session). */
public record AppUser(long id, String username, String displayName, String passwordHash, boolean enabled,
                      Set<Role> roles) implements UserDetails {

    @Serial
    private static final long serialVersionUID = 1L;

    public AppUser {
        roles = Set.copyOf(roles);
    }

    public boolean hasRole(Role role) {
        return roles.contains(role);
    }

    /** Copy without the password hash, for the session. */
    public AppUser withoutPassword() {
        return new AppUser(id, username, displayName, "", enabled, roles);
    }

    @Override
    public Collection<? extends GrantedAuthority> getAuthorities() {
        return roles.stream().map(r -> new SimpleGrantedAuthority(r.authority())).toList();
    }

    @Override
    public String getPassword() {
        return passwordHash;
    }

    @Override
    public String getUsername() {
        return username;
    }

    @Override
    public boolean isEnabled() {
        return enabled;
    }
}
