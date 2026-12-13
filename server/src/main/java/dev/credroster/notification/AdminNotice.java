package dev.credroster.notification;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.data.annotation.Id;
import io.micronaut.data.annotation.MappedEntity;

import java.time.Instant;
import java.util.UUID;

/**
 * An organization-wide event shown to every admin until one dismisses it ({@code resolvedBy} is that admin) or
 * Credroster sees it no longer needs attention ({@code resolvedBy} is null).
 */
@MappedEntity("admin_notice")
public record AdminNotice(
        @Id UUID id,
        UUID organizationId,
        NotificationEvent event,
        @Nullable String targetType,
        @Nullable String targetId,
        String title,
        String summary,
        /** A path within the organization's pages, for example {@code /admin/users/<id>}. */
        @Nullable String link,
        Instant createdAt,
        @Nullable Instant resolvedAt,
        @Nullable UUID resolvedBy) {

    public boolean open() {
        return resolvedAt == null;
    }

    public AdminNotice resolved(Instant when, @Nullable UUID by) {
        return new AdminNotice(id, organizationId, event, targetType, targetId, title, summary, link, createdAt, when,
                by);
    }
}
