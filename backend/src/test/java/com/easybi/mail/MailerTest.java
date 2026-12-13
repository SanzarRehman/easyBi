package com.easybi.mail;

import com.icegreen.greenmail.util.GreenMail;
import com.icegreen.greenmail.util.GreenMailUtil;
import com.icegreen.greenmail.util.ServerSetupTest;
import jakarta.mail.Multipart;
import jakarta.mail.internet.MimeMessage;
import java.util.Properties;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mail.MailSendException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MailerTest {

    private GreenMail smtp;
    private final MailSettingsService settings = mock(MailSettingsService.class);

    @BeforeEach
    void start() {
        smtp = new GreenMail(ServerSetupTest.SMTP.dynamicPort());
        smtp.start();
    }

    @AfterEach
    void stop() {
        smtp.stop();
    }

    @Test
    void sendsHtmlWithATextPartAndAnAttachment() throws Exception {
        when(settings.current()).thenReturn(new MailConfig("127.0.0.1", smtp.getSmtp().getPort(), null, null,
                "bi@example.com", Tls.NONE));
        when(settings.enabled()).thenReturn(true);
        Mailer mailer = new Mailer(settings);
        assertThat(mailer.enabled()).isTrue();
        mailer.send(MailMessage.of("ana@example.com", "Weekly sales", "<p>Hello <b>Ana</b></p>", "Hello Ana")
                .withAttachment("sales.xlsx", new byte[] {1, 2, 3}, "application/octet-stream"));
        MimeMessage[] received = smtp.getReceivedMessages();
        assertThat(received).hasSize(1);
        assertThat(received[0].getSubject()).isEqualTo("Weekly sales");
        assertThat(received[0].getFrom()[0].toString()).contains("bi@example.com").contains("EasyBI");
        String body = GreenMailUtil.getBody(received[0]);
        assertThat(body).contains("Hello <b>Ana</b>").contains("Hello Ana").contains("sales.xlsx");
        assertThat(received[0].getContent()).isInstanceOf(Multipart.class);
    }

    @Test
    void refusesWhenOffAndReportsServerProblemsWithoutSecrets() {
        when(settings.current()).thenReturn(MailConfig.of(MailProperties.unset(), null));
        assertThatThrownBy(() -> new Mailer(settings).send(MailMessage.of("a@b.c", "s", "<p>x</p>", "x")))
                .isInstanceOf(Mailer.MailOff.class).hasMessageContaining("Email is off");
        when(settings.current()).thenReturn(new MailConfig("127.0.0.1", 1, "user", "top-secret", "bi@example.com",
                Tls.NONE));
        assertThatThrownBy(() -> new Mailer(settings).send(MailMessage.of("a@b.c", "s", "<p>x</p>", null)))
                .isInstanceOf(Mailer.SendFailed.class).hasMessageContaining("did not accept")
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("top-secret"));
    }

    @Test
    void connectionSettingsFollowTheTlsMode() {
        Properties starttls = Mailer.sender(new MailConfig("h", 587, "u", "p", "f@x.io", Tls.STARTTLS))
                .getJavaMailProperties();
        assertThat(starttls).containsEntry("mail.smtp.auth", "true").containsEntry("mail.smtp.starttls.required", "true")
                .containsEntry("mail.smtp.ssl.enable", "false").containsEntry("mail.smtp.ssl.checkserveridentity", "true");
        Properties ssl = Mailer.sender(new MailConfig("h", 465, null, null, "f@x.io", Tls.SSL)).getJavaMailProperties();
        assertThat(ssl).containsEntry("mail.smtp.auth", "false").containsEntry("mail.smtp.ssl.enable", "true")
                .containsEntry("mail.smtp.starttls.enable", "false");
        Properties none = Mailer.sender(new MailConfig("h", 25, null, null, "f@x.io", Tls.NONE)).getJavaMailProperties();
        assertThat(none).doesNotContainKey("mail.smtp.ssl.checkserveridentity");
        assertThat(Mailer.describe(new MailSendException("outer", new RuntimeException("x".repeat(400)))))
                .endsWith("…");
        assertThat(Mailer.describe(new RuntimeException())).contains("RuntimeException");
    }
}
