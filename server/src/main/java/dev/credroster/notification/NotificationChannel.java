package dev.credroster.notification;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.data.annotation.Id;
import io.micronaut.data.annotation.MappedEntity;

import java.time.Instant;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/** An address that organization-wide notifications are emailed to, and the events it receives. */
@MappedEntity("notification_channel")
public record NotificationChannel(
        @Id UUID id,
        UUID organizationId,
        String name,
        String kind,
        String address,
        /** Comma separated {@link NotificationEvent} names. */
        String events,
        boolean enabled,
        @Nullable UUID createdBy,
        Instant createdAt) {

    public static final String EMAIL = "EMAIL";

    public Set<NotificationEvent> eventSet() {
        return Arrays.stream(events.split(",")).map(String::trim).filter(e -> !e.isEmpty())
                .flatMap(e -> {
                    try {
                        return java.util.stream.Stream.of(NotificationEvent.valueOf(e));
                    } catch (IllegalArgumentException unknown) {
                        return java.util.stream.Stream.empty();
                    }
                })
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    public boolean receives(NotificationEvent event) {
        return enabled && eventSet().contains(event);
    }

    public static String joinEvents(Set<NotificationEvent> events) {
        return events.stream().map(Enum::name).collect(Collectors.joining(","));
    }
}
