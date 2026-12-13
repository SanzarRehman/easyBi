package com.easybi.mail;

import com.easybi.SemanticTestSupport;
import com.icegreen.greenmail.util.GreenMail;
import com.icegreen.greenmail.util.GreenMailUtil;
import com.icegreen.greenmail.util.ServerSetupTest;
import jakarta.mail.BodyPart;
import jakarta.mail.Multipart;
import jakarta.mail.Part;
import jakarta.mail.internet.MimeMessage;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.springframework.mock.web.MockHttpSession;

import static org.assertj.core.api.Assertions.assertThat;

/** An in-process SMTP server (GreenMail) for email tests; the app is pointed at it through the settings API. */
public abstract class MailTestSupport extends SemanticTestSupport {

    protected static GreenMail smtp;

    @BeforeAll
    static void startSmtp() {
        smtp = new GreenMail(ServerSetupTest.SMTP.dynamicPort());
        smtp.start();
    }

    @AfterAll
    static void stopSmtp() {
        smtp.stop();
    }

    @AfterEach
    void forgetMailSettings() throws Exception {
        platform.sql("delete from mail_setting").update();
        platform.sql("update app_user set email = null").update();
        smtp.purgeEmailFromAllMailboxes();
    }

    /** Points EasyBI at the test SMTP server (no TLS, no login). */
    protected void useTestSmtp() {
        assertThat(put(admin, "/api/admin/mail/settings", Map.of("host", "127.0.0.1",
                "port", smtp.getSmtp().getPort(), "tls", "NONE", "from", "bi@easybi.test"))).hasStatusOk();
    }

    protected void setEmail(long userId, String email) {
        assertThat(put(admin, "/api/admin/users/" + userId + "/email", Map.of("email", email))).hasStatus(204);
    }

    protected long withEmail(MockHttpSession session, String email) {
        long id = userId(session);
        setEmail(id, email);
        return id;
    }

    protected static List<MimeMessage> to(String address) {
        return Arrays.stream(smtp.getReceivedMessages()).filter(m -> {
            try {
                return m.getAllRecipients()[0].toString().equals(address);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }).toList();
    }

    protected static String body(MimeMessage message) {
        return GreenMailUtil.getBody(message).replace("=\r\n", "").replace("=3D", "=");
    }

    /** The bytes of the message's attachments. */
    protected static List<byte[]> attachments(MimeMessage message) throws Exception {
        List<byte[]> found = new ArrayList<>();
        collect(message, found);
        return found;
    }

    private static void collect(Part part, List<byte[]> found) throws Exception {
        if (part.isMimeType("multipart/*")) {
            Multipart multipart = (Multipart) part.getContent();
            for (int i = 0; i < multipart.getCount(); i++) {
                collect(multipart.getBodyPart(i), found);
            }
        } else if (Part.ATTACHMENT.equalsIgnoreCase(part.getDisposition())) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ((BodyPart) part).getInputStream().transferTo(out);
            found.add(out.toByteArray());
        }
    }
}
