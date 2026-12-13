package dev.credroster.notification;

import io.micronaut.core.annotation.Nullable;

import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Something to tell people about, built from data the caller already has so delivering it later needs no lookups.
 * Never holds a credential value, a fingerprint or a token.
 *
 * @param people     people to email about something of their own (owners); skipped when they have no email or are
 *                   deactivated, or when the organization turned owner email off
 * @param toAdmins   whether admins are told: an admin notice, and email to the channels subscribed to the event
 * @param title      one line, for a subject and the notice
 * @param lines      the facts, one per line ("Spec: Deploy key (deploy-key)")
 * @param link       a path within the organization's pages ({@code /credentials}), or null
 * @param targetType what it is about ({@code credential}, {@code exchange_token}, ...), for resolving notices
 */
public record Notification(UUID organizationId, NotificationEvent event, Set<UUID> people, boolean toAdmins,
                           String title, List<String> lines, @Nullable String link, @Nullable String targetType,
                           @Nullable String targetId) {

    public String summary() {
        return String.join("\n", lines);
    }
}
