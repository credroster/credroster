package dev.credroster.exchange;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.data.annotation.Id;
import io.micronaut.data.annotation.MappedEntity;
import io.micronaut.data.annotation.TypeDef;
import io.micronaut.data.model.DataType;

import java.time.Instant;
import java.util.UUID;

/**
 * A person's CLI session: a short-lived bearer token ({@code css_...}) the CLI got by signing in with the browser. It
 * reads that person's own credentials and their teams' shared ones. Only a hash of the token is stored. It has no claims
 * of its own, so it keeps the team values of the browser session that approved it ({@code teamClaims}, a JSON list); a
 * team that follows a SCIM group is checked against SCIM on every read instead.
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
        @Nullable Instant lastUsedAt,
        @TypeDef(type = DataType.JSON) String teamClaims) {

    public CliSession withStatus(TokenStatus newStatus) {
        return new CliSession(id, organizationId, userId, client, tokenHash, expiry, newStatus, createdAt, lastUsedAt,
                teamClaims);
    }

    public CliSession usedAt(Instant when) {
        return new CliSession(id, organizationId, userId, client, tokenHash, expiry, status, createdAt, when,
                teamClaims);
    }

    public boolean isActive(Instant now) {
        return status == TokenStatus.ACTIVE && expiry.isAfter(now);
    }
}
