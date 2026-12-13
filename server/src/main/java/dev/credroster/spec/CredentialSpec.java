package dev.credroster.spec;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.data.annotation.Id;
import io.micronaut.data.annotation.MappedEntity;

import java.time.Instant;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/** An admin-defined description of a credential: which source, which scopes, how to create it. */
@MappedEntity("credential_spec")
public record CredentialSpec(
        @Id UUID id,
        UUID organizationId,
        String name,
        String key,
        String source,
        @Nullable String description,
        @Nullable String instructions,
        String scopes,
        boolean allowUnverified,
        @Nullable String rotationPolicy,
        Instant createdAt,
        /** Whether a value replaced by a newer one is also revoked at the source, when it supports that. */
        boolean revokeReplaced,
        /** When the spec was archived; null while it is in use. An archived spec keeps its key, name and history. */
        @Nullable Instant archivedAt) {

    public boolean isArchived() {
        return archivedAt != null;
    }


    /** What a key may look like: lowercase letters, digits, dashes and underscores, starting and ending alphanumeric. */
    public static final java.util.regex.Pattern KEY =
            java.util.regex.Pattern.compile("[a-z0-9]([a-z0-9_-]{0,62}[a-z0-9])?");

    /** A key suggested for a name: "GitHub packages (read)" becomes "github-packages-read". */
    public static String suggestKey(String name) {
        String key = name == null ? "" : name.toLowerCase(java.util.Locale.ROOT)
                .replaceAll("[^a-z0-9]+", "-").replaceAll("^-+|-+$", "");
        if (key.length() > 64) {
            key = key.substring(0, 64).replaceAll("-+$", "");
        }
        return key.isEmpty() ? "spec" : key;
    }

    /** Scopes are stored comma separated; none of the supported sources use commas inside a scope. */
    public Set<String> scopeSet() {
        if (scopes == null || scopes.isBlank()) {
            return Set.of();
        }
        return Arrays.stream(scopes.split(",")).map(String::trim).filter(s -> !s.isEmpty())
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    public static String joinScopes(Set<String> scopes) {
        return String.join(",", scopes);
    }
}
