package com.easybi.mail;

import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;
import java.util.Properties;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.mail.MailException;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Component;

/**
 * Sends email over SMTP with the settings in effect at the moment of sending ({@link MailSettingsService}), so a
 * change in Admin, Email settings applies to the next email without a restart.
 */
@Component
public class Mailer {

    /** Email is off: no SMTP host is set. */
    public static class MailOff extends RuntimeException {
        public MailOff() {
            super("Email is off: no SMTP server is set (Admin, Email settings)");
        }
    }

    /** The SMTP server refused or could not be reached; the message has no secrets. */
    public static class SendFailed extends RuntimeException {
        public SendFailed(String message, Throwable cause) {
            super(message, cause);
        }
    }

    static final int TIMEOUT_MILLIS = 15_000;

    private final MailSettingsService settings;

    public Mailer(MailSettingsService settings) {
        this.settings = settings;
    }

    public boolean enabled() {
        return settings.enabled();
    }

    /** Sends one message; throws {@link MailOff} or {@link SendFailed}. */
    public void send(MailMessage message) {
        MailConfig config = settings.current();
        if (!config.enabled()) {
            throw new MailOff();
        }
        JavaMailSenderImpl sender = sender(config);
        try {
            MimeMessage mime = sender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(mime, MimeMessageHelper.MULTIPART_MODE_MIXED_RELATED,
                    "UTF-8");
            helper.setFrom(config.from(), "EasyBI");
            helper.setTo(message.to());
            helper.setSubject(message.subject());
            helper.setText(message.text() == null ? "" : message.text(), message.html());
            if (message.attachmentName() != null) {
                helper.addAttachment(message.attachmentName(), new ByteArrayResource(message.attachment()),
                        message.attachmentType());
            }
            sender.send(mime);
        } catch (MessagingException | java.io.UnsupportedEncodingException e) {
            throw new SendFailed("The email could not be built: " + e.getMessage(), e);
        } catch (MailException e) {
            throw new SendFailed(describe(e), e);
        }
    }

    static JavaMailSenderImpl sender(MailConfig c) {
        JavaMailSenderImpl sender = new JavaMailSenderImpl();
        sender.setHost(c.host());
        sender.setPort(c.port());
        sender.setDefaultEncoding("UTF-8");
        if (c.username() != null) {
            sender.setUsername(c.username());
            sender.setPassword(c.password());
        }
        Properties p = sender.getJavaMailProperties();
        p.put("mail.smtp.auth", String.valueOf(c.username() != null));
        p.put("mail.smtp.connectiontimeout", String.valueOf(TIMEOUT_MILLIS));
        p.put("mail.smtp.timeout", String.valueOf(TIMEOUT_MILLIS));
        p.put("mail.smtp.writetimeout", String.valueOf(TIMEOUT_MILLIS));
        p.put("mail.smtp.starttls.enable", String.valueOf(c.tls() == Tls.STARTTLS));
        p.put("mail.smtp.starttls.required", String.valueOf(c.tls() == Tls.STARTTLS));
        p.put("mail.smtp.ssl.enable", String.valueOf(c.tls() == Tls.SSL));
        if (c.tls() != Tls.NONE) {
            p.put("mail.smtp.ssl.checkserveridentity", "true");
        }
        return sender;
    }

    /** The innermost cause's message, which names the problem (refused, timeout, authentication) without secrets. */
    static String describe(Throwable e) {
        Throwable t = e;
        while (t.getCause() != null && t.getCause() != t) {
            t = t.getCause();
        }
        String message = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
        message = message.replaceAll("\\s+", " ").trim();
        return "The SMTP server did not accept the email: " + (message.length() > 300 ? message.substring(0, 300)
                + "…" : message);
    }
}
