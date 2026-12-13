package dev.credroster.adminapi;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.data.annotation.Id;
import io.micronaut.data.annotation.MappedEntity;

import java.time.Instant;
import java.util.UUID;

/**
 * An admin API key: a hashed bearer token ({@code cat_...}) that authenticates automation to the versioned admin API.
 * Several may exist per organization. Only {@code tokenHash} is stored, so the value is shown once.
 */
@MappedEntity("admin_api_key")
public record AdminApiKey(@Id UUID id, UUID organizationId, String name, String tokenHash, String scope,
                         @Nullable UUID createdBy, Instant createdAt, Instant expiresAt,
                         @Nullable Instant lastUsedAt, boolean revoked) {

    /** This key with its last-used time advanced. */
    public AdminApiKey usedAt(Instant when) {
        return new AdminApiKey(id, organizationId, name, tokenHash, scope, createdBy, createdAt, expiresAt, when,
                revoked);
    }

    /** This key marked revoked. */
    public AdminApiKey asRevoked() {
        return new AdminApiKey(id, organizationId, name, tokenHash, scope, createdBy, createdAt, expiresAt, lastUsedAt,
                true);
    }

    public boolean isExpired(Instant now) {
        return !expiresAt.isAfter(now);
    }

    /** Usable right now: neither revoked nor expired. */
    public boolean isUsable(Instant now) {
        return !revoked && !isExpired(now);
    }
}
