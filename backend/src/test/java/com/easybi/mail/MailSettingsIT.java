package com.easybi.mail;

import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;

/** Email settings: admin only, the password write-only and encrypted, the host guard, reset, the test email. */
class MailSettingsIT extends MailTestSupport {

    private static final String PASSWORD = "pw-s3cret-12345";

    @Test
    void settingsArePlatformAdminOnlyAndNeverReturnThePassword() throws Exception {
        MockHttpSession viewer = member("VIEWER", "VIEWER");
        assertThat(get(viewer, "/api/admin/mail/settings")).hasStatus(403);
        assertThat(put(viewer, "/api/admin/mail/settings", Map.of("host", "x"))).hasStatus(403);
        assertThat(body(get(viewer, "/api/mail/status"), 200).get("enabled").asBoolean()).isFalse();

        JsonNode env = body(get(admin, "/api/admin/mail/settings"), 200);
        assertThat(env.get("effective").get("enabled").asBoolean()).as("no host in the test environment").isFalse();
        assertThat(env.get("savedInUi").asBoolean()).isFalse();
        assertThat(env.get("secretKeyConfigured").asBoolean()).isTrue();
        assertThat(env.get("fields").get("tls").get("environment").asString()).isEqualTo("STARTTLS");

        Map<String, Object> request = new HashMap<>(Map.of("host", "127.0.0.1", "port", smtp.getSmtp().getPort(),
                "tls", "NONE", "username", "bot", "password", PASSWORD, "from", "bi@easybi.test"));
        MvcTestResult saved = put(admin, "/api/admin/mail/settings", request);
        JsonNode view = body(saved, 200);
        assertThat(saved.getResponse().getContentAsString()).doesNotContain(PASSWORD);
        assertThat(view.get("password").get("passwordSet").asBoolean()).isTrue();
        assertThat(view.get("password").get("source").asString()).isEqualTo("UI");
        assertThat(view.get("effective").get("enabled").asBoolean()).isTrue();
        assertThat(view.get("effective").get("host").asString()).isEqualTo("127.0.0.1");
        assertThat(view.get("updatedBy").asString()).isEqualTo("admin");
        assertThat(view.get("fields").get("host").get("source").asString()).isEqualTo("UI");
        String secret = platform.sql("select password_secret from mail_setting").query(String.class).single();
        assertThat(secret).isNotBlank().doesNotContain(PASSWORD);
        assertThat(platform.sql("select details::text from audit_event where action = 'MAIL_SETTINGS_UPDATE' "
                + "order by id desc limit 1").query(String.class).single()).contains("password")
                .doesNotContain(PASSWORD);
        assertThat(body(get(viewer, "/api/mail/status"), 200).get("enabled").asBoolean()).isTrue();

        // Blank keeps the password; another host needs it typed again.
        request.remove("password");
        request.put("username", "bot2");
        assertThat(body(put(admin, "/api/admin/mail/settings", request), 200).get("password").get("passwordSet")
                .asBoolean()).isTrue();
        request.put("host", "localhost");
        assertThat(detail(put(admin, "/api/admin/mail/settings", request), 400)).contains("password again");
        request.put("host", "127.0.0.1");
        assertThat(detail(put(admin, "/api/admin/mail/settings", Map.of("host", "http://x:25")), 400))
                .contains("host must be");

        request.put("passwordAction", "CLEAR");
        JsonNode cleared = body(put(admin, "/api/admin/mail/settings", request), 200);
        assertThat(cleared.get("password").get("passwordSet").asBoolean()).isFalse();
        assertThat(cleared.get("password").get("source").asString()).isEqualTo("NONE");

        JsonNode reset = body(post(admin, "/api/admin/mail/settings/reset", Map.of()), 200);
        assertThat(reset.get("savedInUi").asBoolean()).isFalse();
        assertThat(reset.get("effective").get("enabled").asBoolean()).isFalse();
        assertThat(platform.sql("select count(*) from audit_event where action = 'MAIL_SETTINGS_RESET'")
                .query(Long.class).single()).isPositive();
    }

    @Test
    void theTestEmailGoesToTheAdministratorsOwnAddress() throws Exception {
        assertThat(detail(post(admin, "/api/admin/mail/settings/test", Map.of()), 409)).contains("Email is off");
        useTestSmtp();
        assertThat(detail(post(admin, "/api/admin/mail/settings/test", Map.of()), 409)).contains("no email address");

        long adminId = userId(admin);
        MockHttpSession viewer = member("VIEWER", "VIEWER");
        assertThat(put(viewer, "/api/admin/users/" + adminId + "/email", Map.of("email", "x@y.z"))).hasStatus(403);
        assertThat(detail(put(admin, "/api/admin/users/" + adminId + "/email", Map.of("email", "not an address")),
                400)).contains("email address");
        assertThat(put(admin, "/api/admin/users/99999999/email", Map.of("email", "x@y.z"))).hasStatus(404);
        setEmail(adminId, "admin@easybi.test");

        JsonNode ok = body(post(admin, "/api/admin/mail/settings/test", Map.of()), 200);
        assertThat(ok.get("ok").asBoolean()).isTrue();
        assertThat(ok.get("to").asString()).isEqualTo("admin@easybi.test");
        assertThat(to("admin@easybi.test")).hasSize(1);
        assertThat(to("admin@easybi.test").getFirst().getSubject()).isEqualTo("EasyBI test email");

        assertThat(put(admin, "/api/admin/mail/settings", Map.of("host", "127.0.0.1", "port", 1, "tls", "NONE")))
                .hasStatusOk();
        JsonNode failed = body(post(admin, "/api/admin/mail/settings/test", Map.of()), 200);
        assertThat(failed.get("ok").asBoolean()).isFalse();
        assertThat(failed.get("message").asString()).contains("did not accept");
        assertThat(platform.sql("select count(*) from audit_event where action = 'MAIL_SETTINGS_TEST' "
                + "and outcome = 'FAILURE'").query(Long.class).single()).isPositive();

        assertThat(put(admin, "/api/admin/users/" + adminId + "/email", Map.of("email", " "))).hasStatus(204);
        assertThat(platform.sql("select email from app_user where id = ?").param(adminId).query(String.class)
                .optional()).isEmpty();
    }
}
