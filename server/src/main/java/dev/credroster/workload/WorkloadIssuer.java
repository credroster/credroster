package dev.credroster.workload;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.data.annotation.Id;
import io.micronaut.data.annotation.MappedEntity;

import java.util.UUID;

/**
 * A named OIDC issuer an admin configures once and reuses in trust policies, so a self-hosted instance's address is
 * typed once rather than on every policy. {@code family} (github, github-enterprise, gitlab, gitea, forgejo, buildkite,
 * kubernetes or generic) says how the real issuer URL is derived from {@code baseUrl} and which claims identify a
 * pipeline there; see {@link WorkloadIssuerService}. {@code baseUrl} is null for the families with a fixed issuer
 * (github, buildkite).
 */
@MappedEntity("workload_issuer")
public record WorkloadIssuer(@Id UUID id, UUID organizationId, String name, String family,
                             @Nullable String baseUrl) {
}
