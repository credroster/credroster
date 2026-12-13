package dev.credroster.scim;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.data.annotation.Id;
import io.micronaut.data.annotation.MappedEntity;

import java.time.Instant;
import java.util.UUID;

/** A group the identity provider sent over SCIM. It is kept for the identity provider and grants nothing. */
@MappedEntity("scim_group")
public record ScimGroup(@Id UUID id, UUID organizationId, @Nullable String externalId, String displayName,
                        Instant createdAt, Instant updatedAt) {

    public ScimGroup with(@Nullable String newExternalId, String newDisplayName, Instant now) {
        return new ScimGroup(id, organizationId, newExternalId, newDisplayName, createdAt, now);
    }
}
