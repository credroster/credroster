package dev.credroster.notification;

import dev.credroster.source.OutboundUrlGuard;
import io.micronaut.core.annotation.Nullable;
import jakarta.inject.Singleton;
import jakarta.mail.Authenticator;
import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.PasswordAuthentication;
import jakarta.mail.Session;
import jakarta.mail.Transport;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;

import java.io.UnsupportedEncodingException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Date;
import java.util.Properties;

/**
 * Sends email over SMTP with Jakarta Mail, building a session per message from the organization's settings (they differ
 * per organization and change at runtime, which Micronaut Email's static configuration does not allow).
 *
 * <p>Timeouts are short (10 seconds to connect, 30 to talk), well under the job queue's five minutes after which a
 * running job counts as abandoned, so a slow server cannot make another instance send the same message again.
 */
@Singleton
public class SmtpMailSender implements MailSender {

    static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(10);
    static final Duration IO_TIMEOUT = Duration.ofSeconds(30);

    private final OutboundUrlGuard guard;

    public SmtpMailSender(OutboundUrlGuard guard) {
        this.guard = guard;
    }

    @Override
    public void send(NotificationSettings settings, @Nullable String password, Mail mail) {
        if (!settings.emailConfigured()) {
            throw new MailException("Email is not set up for this organization.", null);
        }
        try {
            guard.checkHost(settings.smtpHost());
        } catch (IllegalArgumentException e) {
            throw new MailException("SMTP server: " + e.getMessage(), e);
        }
        boolean tls = settings.smtpSecurity() == SmtpSecurity.TLS;
        String protocol = tls ? "smtps" : "smtp";
        Properties props = new Properties();
        props.put("mail.transport.protocol", protocol);
        props.put("mail." + protocol + ".host", settings.smtpHost());
        props.put("mail." + protocol + ".port", String.valueOf(settings.smtpPort()));
        props.put("mail." + protocol + ".connectiontimeout", String.valueOf(CONNECT_TIMEOUT.toMillis()));
        props.put("mail." + protocol + ".timeout", String.valueOf(IO_TIMEOUT.toMillis()));
        props.put("mail." + protocol + ".writetimeout", String.valueOf(IO_TIMEOUT.toMillis()));
        if (settings.smtpSecurity() == SmtpSecurity.STARTTLS) {
            props.put("mail.smtp.starttls.enable", "true");
            props.put("mail.smtp.starttls.required", "true");
        }
        if (settings.smtpSecurity() != SmtpSecurity.NONE) {
            props.put("mail." + protocol + ".ssl.checkserveridentity", "true");
        }
        boolean auth = settings.smtpUsername() != null;
        props.put("mail." + protocol + ".auth", String.valueOf(auth));
        Session session = Session.getInstance(props, auth ? new Authenticator() {
            @Override
            protected PasswordAuthentication getPasswordAuthentication() {
                return new PasswordAuthentication(settings.smtpUsername(), password == null ? "" : password);
            }
        } : null);
        try {
            MimeMessage message = new MimeMessage(session);
            message.setFrom(mail.fromName() == null ? new InternetAddress(mail.fromAddress())
                    : new InternetAddress(mail.fromAddress(), mail.fromName(), StandardCharsets.UTF_8.name()));
            message.setRecipients(Message.RecipientType.TO, InternetAddress.parse(mail.to(), true));
            message.setSubject(mail.subject(), StandardCharsets.UTF_8.name());
            message.setText(mail.text(), StandardCharsets.UTF_8.name());
            message.setSentDate(new Date());
            message.setHeader("Auto-Submitted", "auto-generated");
            Transport.send(message);
        } catch (MessagingException | UnsupportedEncodingException e) {
            throw new MailException(describe(e), e);
        }
    }

    /** A short reason for the admin, without the server's whole conversation. */
    private static String describe(Exception e) {
        String message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        Throwable cause = e.getCause();
        if (cause != null && cause.getMessage() != null && !message.contains(cause.getMessage())) {
            message = message + ": " + cause.getMessage();
        }
        message = message.replaceAll("\\s+", " ").trim();
        return message.length() > 300 ? message.substring(0, 300) + "…" : message;
    }
}
