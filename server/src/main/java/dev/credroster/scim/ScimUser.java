package dev.credroster.scim;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.data.annotation.Id;
import io.micronaut.data.annotation.MappedEntity;

import java.time.Instant;
import java.util.UUID;

/** A person provisioned over SCIM, with the identity provider's id for them ({@code externalId}), if it sent one. */
@MappedEntity("scim_user")
public record ScimUser(@Id UUID userId, UUID organizationId, @Nullable String externalId, Instant createdAt) {

    public ScimUser withExternalId(@Nullable String newExternalId) {
        return new ScimUser(userId, organizationId, newExternalId, createdAt);
    }
}
