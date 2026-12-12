package com.easybi.ai.settings;

import com.easybi.ai.AiChannel.Kind;
import com.easybi.ai.settings.AiSettingsApi.SaveResult;
import com.easybi.ai.settings.AiSettingsApi.SettingsView;
import com.easybi.ai.settings.AiSettingsApi.TestRequest;
import com.easybi.ai.settings.AiSettingsApi.TestResult;
import com.easybi.ai.settings.AiSettingsApi.UpdateRequest;
import com.easybi.common.ApiException;
import com.easybi.identity.AppUser;
import java.util.Locale;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The AI channel settings, for platform administrators only: the base URL may point at internal hosts (a model on
 * the server is {@code host.docker.internal}), so nobody else may set it, and the API key is write-only.
 */
@RestController
@RequestMapping("/api/admin/ai/settings")
@PreAuthorize("hasRole('PLATFORM_ADMIN')")
public class AiSettingsController {

    private final AiSettingsService settings;
    private final AiChannelTester tester;

    public AiSettingsController(AiSettingsService settings, AiChannelTester tester) {
        this.settings = settings;
        this.tester = tester;
    }

    @GetMapping
    public SettingsView get() {
        return settings.view();
    }

    @PutMapping("/{channel}")
    public SaveResult update(@AuthenticationPrincipal AppUser user, @PathVariable String channel,
                             @RequestBody UpdateRequest body) {
        return settings.update(user, kind(channel), body);
    }

    @PostMapping("/{channel}/reset")
    public SaveResult reset(@AuthenticationPrincipal AppUser user, @PathVariable String channel) {
        return settings.reset(user, kind(channel));
    }

    @PostMapping("/{channel}/test")
    public TestResult test(@AuthenticationPrincipal AppUser user, @PathVariable String channel,
                           @RequestBody(required = false) TestRequest body) {
        return tester.test(user, kind(channel), body);
    }

    static Kind kind(String channel) {
        try {
            return Kind.valueOf(channel.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new ApiException(HttpStatus.NOT_FOUND, "Unknown AI channel; use interactive or metadata");
        }
    }
}
