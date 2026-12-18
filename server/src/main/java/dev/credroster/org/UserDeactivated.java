package dev.credroster.org;

import java.util.UUID;

/**
 * A person, identity or team was deactivated (by an admin, the admin API, SCIM or offboarding). Published inside the
 * transaction that deactivates them, so listeners' writes commit or roll back with it.
 */
public record UserDeactivated(UUID organizationId, UUID userId, UUID actorId) {
}
