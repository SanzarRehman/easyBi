package com.easybi.mail;

import com.easybi.audit.AuditService;
import com.easybi.common.ApiException;
import com.easybi.identity.AppUser;
import com.easybi.mail.MailSettingsApi.MailStatus;
import com.easybi.mail.MailSettingsApi.SettingsView;
import com.easybi.mail.MailSettingsApi.TestResult;
import com.easybi.mail.MailSettingsApi.UpdateRequest;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Email settings for platform administrators only (the host may be an internal server, and the password is
 * write-only), a test email to the administrator's own address, users' addresses, and whether email is on (for
 * everyone).
 */
@RestController
public class MailSettingsController {

    /** An address for a user; blank clears it (the identity provider's address applies again). */
    public record EmailRequest(String email) {
    }

    private final MailSettingsService settings;
    private final Mailer mailer;
    private final UserEmails emails;
    private final AuditService audit;

    public MailSettingsController(MailSettingsService settings, Mailer mailer, UserEmails emails, AuditService audit) {
        this.settings = settings;
        this.mailer = mailer;
        this.emails = emails;
        this.audit = audit;
    }

    @GetMapping("/api/mail/status")
    public MailStatus status() {
        return new MailStatus(settings.enabled());
    }

    @GetMapping("/api/admin/mail/settings")
    @PreAuthorize("hasRole('PLATFORM_ADMIN')")
    public SettingsView get() {
        return settings.view();
    }

    @PutMapping("/api/admin/mail/settings")
    @PreAuthorize("hasRole('PLATFORM_ADMIN')")
    public SettingsView update(@AuthenticationPrincipal AppUser user, @RequestBody UpdateRequest body) {
        return settings.update(user, body);
    }

    @PostMapping("/api/admin/mail/settings/reset")
    @PreAuthorize("hasRole('PLATFORM_ADMIN')")
    public SettingsView reset(@AuthenticationPrincipal AppUser user) {
        return settings.reset(user);
    }

    /** Sends one short email to the administrator's own address with the settings in effect. */
    @PostMapping("/api/admin/mail/settings/test")
    @PreAuthorize("hasRole('PLATFORM_ADMIN')")
    public TestResult test(@AuthenticationPrincipal AppUser user) {
        if (!settings.enabled()) {
            throw new ApiException(HttpStatus.CONFLICT, "Email is off: set an SMTP host first");
        }
        String to = emails.of(user.id()).orElseThrow(() -> new ApiException(HttpStatus.CONFLICT,
                "Your account has no email address. Set one under Admin, Users (or in the identity provider)."));
        long start = System.nanoTime();
        TestResult result;
        try {
            mailer.send(MailMessage.of(to, "EasyBI test email", "<p>This is a test email from EasyBI. Email "
                    + "delivery works.</p>", "This is a test email from EasyBI. Email delivery works."));
            result = new TestResult(true, to, millis(start), "Sent. Check the inbox of " + to + ".");
        } catch (Mailer.SendFailed | Mailer.MailOff e) {
            result = new TestResult(false, to, millis(start), e.getMessage());
        }
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("ok", result.ok());
        details.put("host", settings.current().host());
        audit.record(user.username(), "MAIL_SETTINGS_TEST", "MAIL_SETTINGS", "smtp",
                result.ok() ? AuditService.Outcome.SUCCESS : AuditService.Outcome.FAILURE, details);
        return result;
    }

    @PutMapping("/api/admin/users/{id}/email")
    @PreAuthorize("hasRole('PLATFORM_ADMIN')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void setEmail(@AuthenticationPrincipal AppUser user, @PathVariable long id,
                         @RequestBody EmailRequest body) {
        String email = body == null ? null : MailSettingsService.blank(body.email());
        if (email != null && (email.length() > 320 || !MailSettingsService.ADDRESS.matcher(email).matches())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Enter one email address, such as ana@example.com");
        }
        if (!emails.set(id, email)) {
            throw new ApiException(HttpStatus.NOT_FOUND, "User not found");
        }
        audit.record(user.username(), email == null ? "USER_EMAIL_CLEARED" : "USER_EMAIL_SET", "USER", id,
                Map.of());
    }

    private static long millis(long start) {
        return (System.nanoTime() - start) / 1_000_000;
    }
}
