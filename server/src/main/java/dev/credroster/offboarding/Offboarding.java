package dev.credroster.offboarding;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.data.annotation.Id;
import io.micronaut.data.annotation.MappedEntity;

import java.time.Instant;
import java.util.UUID;

/** A finished offboarding. {@code report} is the {@link OffboardingReport} as JSON. */
@MappedEntity("offboarding")
public record Offboarding(@Id UUID id, UUID organizationId, UUID userId, @Nullable UUID startedBy, Instant startedAt,
                          String report) {
}
