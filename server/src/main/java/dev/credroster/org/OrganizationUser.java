package dev.credroster.org;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.data.annotation.Id;
import io.micronaut.data.annotation.MappedEntity;

import java.time.Instant;
import java.util.UUID;

@MappedEntity("organization_user")
public record OrganizationUser(
        @Id UUID id,
        UUID organizationId,
        String name,
        @Nullable String email,
        UserType type,
        UserStatus status,
        boolean admin,
        Instant createdAt) {

    public boolean isIdentity() {
        return type == UserType.IDENTITY;
    }

    public boolean isPerson() {
        return type == UserType.PERSON;
    }

    public boolean isTeam() {
        return type == UserType.TEAM;
    }

    public boolean isActive() {
        return status == UserStatus.ACTIVE;
    }

    public OrganizationUser withStatus(UserStatus newStatus) {
        return new OrganizationUser(id, organizationId, name, email, type, newStatus, admin, createdAt);
    }

    public OrganizationUser withName(String newName) {
        return new OrganizationUser(id, organizationId, newName, email, type, status, admin, createdAt);
    }

    public OrganizationUser withAdmin(boolean newAdmin) {
        return new OrganizationUser(id, organizationId, name, email, type, status, newAdmin, createdAt);
    }
}
