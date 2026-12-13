package dev.credroster.exchange;

import io.micronaut.core.annotation.Introspected;
import io.micronaut.core.annotation.Nullable;

import java.time.Instant;
import java.util.UUID;

/** How often one exchange token read one spec's credentials, from the audit log. */
@Introspected
public record TokenReads(UUID exchangeTokenId, UUID specId, long recentReads, @Nullable Instant lastReadAt) {
}
