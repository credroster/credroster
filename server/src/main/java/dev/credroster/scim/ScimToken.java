package dev.credroster.scim;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.data.annotation.Id;
import io.micronaut.data.annotation.MappedEntity;

import java.time.Instant;
import java.util.UUID;

@MappedEntity("scim_token")
public record ScimToken(@Id UUID organizationId, String tokenHash, Instant createdAt, @Nullable UUID createdBy) {
}
