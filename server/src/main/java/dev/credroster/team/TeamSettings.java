package dev.credroster.team;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.data.annotation.Id;
import io.micronaut.data.annotation.MappedEntity;

import java.time.Instant;
import java.util.UUID;

/** The team rule a global admin set (Site settings → Teams). No row means no teams. */
@MappedEntity("team_settings")
public record TeamSettings(@Id UUID organizationId, boolean enabled, @Nullable String claim, @Nullable String prefix,
                           Instant updatedAt) {
}
