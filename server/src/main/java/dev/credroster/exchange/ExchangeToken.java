package dev.credroster.exchange;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.data.annotation.Id;
import io.micronaut.data.annotation.MappedEntity;

import java.time.Instant;
import java.util.UUID;

/** Only a hash of the token value is stored; the value is shown once at creation. */
@MappedEntity("exchange_token")
public record ExchangeToken(
        @Id UUID id,
        UUID organizationId,
        UUID userId,
        UUID createdBy,
        String application,
        String tokenHash,
        Instant expiry,
        TokenStatus status,
        Instant createdAt,
        @Nullable Instant lastUsedAt) {

    public ExchangeToken withStatus(TokenStatus newStatus) {
        return new ExchangeToken(id, organizationId, userId, createdBy, application, tokenHash, expiry, newStatus,
                createdAt, lastUsedAt);
    }

    public ExchangeToken usedAt(Instant when) {
        return new ExchangeToken(id, organizationId, userId, createdBy, application, tokenHash, expiry, status,
                createdAt, when);
    }
}
