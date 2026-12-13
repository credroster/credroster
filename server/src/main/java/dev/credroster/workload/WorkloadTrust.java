package dev.credroster.workload;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.data.annotation.Id;
import io.micronaut.data.annotation.MappedEntity;

import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * A trust policy: which workload tokens Credroster accepts, and which credentials a workload with one may read, acting as
 * a shared identity. {@code claims} is a JSON object.
 */
@MappedEntity("workload_trust")
public record WorkloadTrust(@Id UUID id, UUID organizationId, String name, String issuer, String audience,
                            String claims, UUID userId, String specIds,
                            @Nullable Long maxTokenAgeSeconds, boolean enabled, Instant createdAt) {

    public Set<UUID> specIdSet() {
        if (specIds == null || specIds.isBlank()) {
            return Set.of();
        }
        return Arrays.stream(specIds.split(",")).map(String::trim).filter(s -> !s.isEmpty()).map(UUID::fromString)
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    /** How long ago an OIDC token may have been issued for this policy to accept it, or empty for no limit. */
    public Optional<Duration> maxTokenAge() {
        return Optional.ofNullable(maxTokenAgeSeconds).map(Duration::ofSeconds);
    }

    public static String joinSpecIds(Set<UUID> ids) {
        return ids.stream().map(UUID::toString).collect(Collectors.joining(","));
    }
}
