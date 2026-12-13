package dev.credroster.notification;

import io.micronaut.core.annotation.Nullable;

/** Sends one email through an organization's SMTP server. Replaced by a fake in tests. */
public interface MailSender {

    /** A message: plain text only, so nothing in it is interpreted as markup. */
    record Mail(String fromAddress, @Nullable String fromName, String to, String subject, String text) {
    }

    /**
     * @param password the SMTP password, or null when the server needs none
     * @throws MailException when the server refused the message or could not be reached; the message is safe to show
     *                       an admin
     */
    void send(NotificationSettings settings, @Nullable String password, Mail mail);

    class MailException extends RuntimeException {
        public MailException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
