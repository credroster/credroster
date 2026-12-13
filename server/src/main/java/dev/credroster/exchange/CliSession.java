package dev.credroster.exchange;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.data.annotation.Id;
import io.micronaut.data.annotation.MappedEntity;

import java.time.Instant;
import java.util.UUID;

/**
 * A person's CLI session: a short-lived bearer token ({@code css_...}) the CLI got by signing in with the browser. It
 * reads only that person's own credentials. Only a hash of the token is stored.
 */
@MappedEntity("cli_session")
public record CliSession(
        @Id UUID id,
        UUID organizationId,
        UUID userId,
        String client,
        String tokenHash,
        Instant expiry,
        TokenStatus status,
        Instant createdAt,
        @Nullable Instant lastUsedAt) {

    public CliSession withStatus(TokenStatus newStatus) {
        return new CliSession(id, organizationId, userId, client, tokenHash, expiry, newStatus, createdAt, lastUsedAt);
    }

    public CliSession usedAt(Instant when) {
        return new CliSession(id, organizationId, userId, client, tokenHash, expiry, status, createdAt, when);
    }

    public boolean isActive(Instant now) {
        return status == TokenStatus.ACTIVE && expiry.isAfter(now);
    }
}
