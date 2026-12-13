package dev.credroster.notification;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.data.annotation.Id;
import io.micronaut.data.annotation.MappedEntity;

import java.time.Instant;
import java.util.UUID;

/**
 * An organization's email settings. The SMTP password lives in Credroster's own secret store; {@code smtpPasswordRef}
 * is its path, so it can be replaced but never read back through the API.
 */
@MappedEntity("notification_settings")
public record NotificationSettings(
        @Id UUID organizationId,
        boolean ownerEmails,
        @Nullable String smtpHost,
        @Nullable Integer smtpPort,
        @Nullable SmtpSecurity smtpSecurity,
        @Nullable String smtpUsername,
        @Nullable String smtpPasswordRef,
        @Nullable String fromAddress,
        @Nullable String fromName,
        Instant updatedAt) {

    public static NotificationSettings empty(UUID organizationId, Instant now) {
        return new NotificationSettings(organizationId, true, null, null, null, null, null, null, null, now);
    }

    /** Whether email can be sent: a server and a from address are set. */
    public boolean emailConfigured() {
        return smtpHost != null && smtpPort != null && smtpSecurity != null && fromAddress != null;
    }
}
