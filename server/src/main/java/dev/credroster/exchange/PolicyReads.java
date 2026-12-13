package dev.credroster.exchange;

import io.micronaut.core.annotation.Introspected;
import io.micronaut.core.annotation.Nullable;

import java.time.Instant;
import java.util.UUID;

/** How often workloads let in by one trust policy read one spec's credentials, from the audit log. */
@Introspected
public record PolicyReads(UUID workloadTrustId, UUID specId, long recentReads, @Nullable Instant lastReadAt) {
}
