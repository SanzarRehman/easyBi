package com.easybi.identity;

import com.easybi.common.ApiException;
import com.easybi.identity.UserRepository.DirectoryEntry;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * A minimal people picker (adding workspace members, choosing whom to share with). It returns only id, username
 * and display name of enabled users. Open to every signed-in user who holds a platform role other than VIEWER, and
 * to viewers who administer a workspace (they add its members); plain viewers get 403.
 */
@RestController
public class UserDirectoryController {

    static final int MAX_LIMIT = 50;

    private final UserRepository users;

    public UserDirectoryController(UserRepository users) {
        this.users = users;
    }

    @GetMapping("/api/users/directory")
    public List<DirectoryEntry> directory(@AuthenticationPrincipal AppUser user,
                                          @RequestParam(required = false) String q,
                                          @RequestParam(defaultValue = "20") int limit) {
        if (q != null && q.length() > 100) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Search text is too long");
        }
        boolean nonViewerRole = user.roles().stream().anyMatch(r -> r != Role.VIEWER);
        if (!nonViewerRole && !users.administersAWorkspace(user.id())) {
            throw new ApiException(HttpStatus.FORBIDDEN, "You do not have permission to do this");
        }
        return users.directory(q, Math.clamp(limit, 1, MAX_LIMIT));
    }
}
