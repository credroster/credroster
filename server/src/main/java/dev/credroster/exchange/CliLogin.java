package dev.credroster.exchange;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.data.annotation.Id;
import io.micronaut.data.annotation.MappedEntity;
import io.micronaut.data.annotation.TypeDef;
import io.micronaut.data.model.DataType;

import java.time.Instant;
import java.util.UUID;

/**
 * A CLI login a person approved in the browser: a one-time code, bound to the CLI's PKCE challenge, that the CLI swaps
 * for a {@link CliSession}. Only a hash of the code is stored. {@code teamClaims} are the team values of the browser
 * session that approved it (a JSON list), which the CLI session keeps.
 */
@MappedEntity("cli_login")
public record CliLogin(
        @Id UUID id,
        UUID organizationId,
        UUID userId,
        String codeHash,
        String challenge,
        String client,
        Instant expiry,
        Instant createdAt,
        @Nullable Instant usedAt,
        @TypeDef(type = DataType.JSON) String teamClaims) {

    public CliLogin used(Instant when) {
        return new CliLogin(id, organizationId, userId, codeHash, challenge, client, expiry, createdAt, when,
                teamClaims);
    }
}
