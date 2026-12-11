package com.easybi.workspace;

import com.easybi.identity.AppUser;
import com.easybi.workspace.WorkspaceService.MemberRole;
import com.easybi.workspace.WorkspaceService.SpaceChange;
import com.easybi.workspace.WorkspaceService.SpaceColor;
import com.easybi.workspace.WorkspaceService.SpaceIcon;
import com.easybi.workspace.WorkspaceService.WorkspaceDetail;
import com.easybi.workspace.WorkspaceService.WorkspaceView;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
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

@RestController
@RequestMapping("/api/workspaces")
public class WorkspaceController {

    private final WorkspaceService workspaces;

    public WorkspaceController(WorkspaceService workspaces) {
        this.workspaces = workspaces;
    }

    public record CreateRequest(@NotBlank @Size(max = 120) String name, @Size(max = 1000) String description,
                                SpaceColor color, SpaceIcon icon) {
    }

    /** Replaces name, description and appearance; a null color, icon or description clears it. */
    public record UpdateRequest(@NotBlank @Size(max = 120) String name, @Size(max = 1000) String description,
                                SpaceColor color, SpaceIcon icon) {
    }

    /** The colors and icons a space can use. */
    public record Appearance(List<SpaceColor> colors, List<SpaceIcon> icons) {
    }

    public record MemberRequest(@NotNull MemberRole role) {
    }

    @GetMapping
    public List<WorkspaceView> list(@AuthenticationPrincipal AppUser user) {
        return workspaces.list(user);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Long> create(@AuthenticationPrincipal AppUser user, @Valid @RequestBody CreateRequest body) {
        return Map.of("id", workspaces.create(user, new SpaceChange(body.name(), body.description(), body.color(),
                body.icon())));
    }

    @GetMapping("/appearance")
    public Appearance appearance() {
        return new Appearance(List.of(SpaceColor.values()), List.of(SpaceIcon.values()));
    }

    @PutMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void update(@AuthenticationPrincipal AppUser user, @PathVariable long id,
                       @Valid @RequestBody UpdateRequest body) {
        workspaces.update(user, id, new SpaceChange(body.name(), body.description(), body.color(), body.icon()));
    }

    @GetMapping("/{id}")
    public WorkspaceDetail get(@AuthenticationPrincipal AppUser user, @PathVariable long id) {
        return workspaces.get(user, id);
    }

    @PutMapping("/{id}/members/{userId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void setMember(@AuthenticationPrincipal AppUser user, @PathVariable long id, @PathVariable long userId,
                          @Valid @RequestBody MemberRequest body) {
        workspaces.setMember(user, id, userId, body.role());
    }

    @DeleteMapping("/{id}/members/{userId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void removeMember(@AuthenticationPrincipal AppUser user, @PathVariable long id, @PathVariable long userId) {
        workspaces.removeMember(user, id, userId);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void archive(@AuthenticationPrincipal AppUser user, @PathVariable long id) {
        workspaces.archive(user, id);
    }
}
