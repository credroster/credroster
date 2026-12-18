package dev.credroster.team;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.data.annotation.Id;
import io.micronaut.data.annotation.MappedEntity;

import java.time.Instant;
import java.util.UUID;

/**
 * What only a team has; the team itself is an {@code organization_user} of type TEAM with the same id, which owns the
 * team's shared credentials and carries its name and status.
 *
 * @param claimValue  the identity provider's value the team rule matched
 * @param scimGroupId the SCIM group the team follows, once one with its value was seen; SCIM then decides its members
 */
@MappedEntity("team")
public record Team(@Id UUID userId, UUID organizationId, String key, String claimValue, @Nullable UUID scimGroupId,
                   Instant createdAt) {

    public Team linkedTo(@Nullable UUID groupId) {
        return new Team(userId, organizationId, key, claimValue, groupId, createdAt);
    }

    public Team withClaimValue(String value) {
        return new Team(userId, organizationId, key, value, scimGroupId, createdAt);
    }

    public boolean followsScim() {
        return scimGroupId != null;
    }
}
