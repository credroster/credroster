package dev.credroster.notification;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.data.annotation.Id;
import io.micronaut.data.annotation.MappedEntity;

import java.time.Instant;
import java.util.UUID;

/** One email: to whom, about what, and whether it was sent. Never holds a credential value or a token. */
@MappedEntity("notification_delivery")
public record NotificationDelivery(
        @Id UUID id,
        UUID organizationId,
        @Nullable UUID channelId,
        String recipient,
        NotificationEvent event,
        String subject,
        String body,
        Status status,
        int attempts,
        @Nullable String lastError,
        Instant createdAt,
        @Nullable Instant sentAt) {

    public enum Status { PENDING, SENT, FAILED }

    public NotificationDelivery sent(Instant when, int attempt) {
        return new NotificationDelivery(id, organizationId, channelId, recipient, event, subject, body, Status.SENT,
                attempt, null, createdAt, when);
    }

    public NotificationDelivery failedAttempt(String error, int attempt, boolean last) {
        return new NotificationDelivery(id, organizationId, channelId, recipient, event, subject, body,
                last ? Status.FAILED : Status.PENDING, attempt, error, createdAt, sentAt);
    }
}
