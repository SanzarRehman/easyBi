package com.easybi.profile;

import com.easybi.identity.AppUser;
import com.easybi.profile.ProfileService.JobView;
import com.easybi.profile.ProfileService.StartRequest;
import com.easybi.profile.ProfileService.TableProfile;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Column profiling (PROF-01). Profiles read every row regardless of row policies, so everything here is limited to
 * data stewards, data administrators and platform administrators.
 */
@RestController
@RequestMapping("/api/profiles")
@PreAuthorize("hasAnyRole('PLATFORM_ADMIN', 'DATA_ADMIN', 'DATA_STEWARD')")
public class ProfileController {

    private final ProfileService profiles;

    public ProfileController(ProfileService profiles) {
        this.profiles = profiles;
    }

    @PostMapping("/jobs")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Map<String, Long> start(@AuthenticationPrincipal AppUser user, @RequestBody StartRequest body) {
        return Map.of("id", profiles.start(user, body));
    }

    @GetMapping("/jobs")
    public List<JobView> jobs(@RequestParam(defaultValue = "20") int limit,
                              @RequestParam(required = false) Long tableId) {
        return profiles.jobs(limit, tableId);
    }

    @GetMapping("/jobs/{id}")
    public JobView job(@PathVariable long id) {
        return profiles.job(id);
    }

    @GetMapping("/tables/{tableId}")
    public TableProfile table(@PathVariable long tableId) {
        return profiles.table(tableId);
    }
}
