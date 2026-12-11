package com.easybi.identity;

import java.util.EnumSet;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/**
 * Local accounts only: creates the first administrator when the platform has no users yet. Fails fast with a
 * clear message when no bootstrap password is configured, rather than starting a platform nobody can sign in to.
 */
@Component
public class AdminBootstrap implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(AdminBootstrap.class);

    private final UserRepository users;
    private final UserService userService;
    private final String username;
    private final String password;
    private final AuthProperties auth;

    public AdminBootstrap(UserRepository users, UserService userService, AuthProperties auth,
                          @Value("${easybi.bootstrap.admin-username}") String username,
                          @Value("${easybi.bootstrap.admin-password:}") String password) {
        this.users = users;
        this.userService = userService;
        this.username = username;
        this.password = password;
        this.auth = auth;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (auth.isOidc() || users.count() > 0) {
            // With Keycloak, administrators are whoever holds PLATFORM_ADMIN there.
            return;
        }
        if (password == null || password.isBlank()) {
            throw new IllegalStateException(
                    "No users exist yet: set EASYBI_ADMIN_PASSWORD to create the first administrator");
        }
        userService.createUser("system", username, "Administrator", password,
                EnumSet.of(Role.PLATFORM_ADMIN, Role.DATA_ADMIN));
        log.info("Created the first administrator account '{}'", username);
    }
}
