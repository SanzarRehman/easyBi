package com.easybi.mail;

/**
 * One email to one address: an HTML body with a plain-text alternative and an optional attachment.
 *
 * @param attachmentName null: no attachment
 */
public record MailMessage(String to, String subject, String html, String text, String attachmentName,
                          byte[] attachment, String attachmentType) {

    public static MailMessage of(String to, String subject, String html, String text) {
        return new MailMessage(to, subject, html, text, null, null, null);
    }

    public MailMessage withAttachment(String name, byte[] bytes, String type) {
        return new MailMessage(to, subject, html, text, name, bytes, type);
    }
}
