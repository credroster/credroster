package dev.credroster.team;

import io.micronaut.data.annotation.Id;
import io.micronaut.data.annotation.MappedEntity;

import java.time.Instant;
import java.util.UUID;

/** A member a global admin made a team admin. It counts only while the identity provider says they are in the team. */
@MappedEntity("team_admin")
public record TeamAdmin(@Id UUID id, UUID teamId, UUID userId, UUID assignedBy, Instant assignedAt) {
}
