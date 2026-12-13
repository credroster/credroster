package dev.credroster.scim;

import io.micronaut.data.annotation.Id;
import io.micronaut.data.annotation.MappedEntity;

import java.util.UUID;

@MappedEntity("scim_group_member")
public record ScimGroupMember(@Id UUID id, UUID groupId, UUID userId) {
}
