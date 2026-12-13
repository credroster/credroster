package dev.credroster.review;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.serde.annotation.Serdeable;

import java.time.Instant;
import java.util.List;

/**
 * What the reviewer was shown about an item when the review started. It is the evidence, so it is never updated: a
 * spec edited or an application added later does not change what was asked.
 */
@Serdeable
public record ItemSnapshot(String ownerName, boolean ownerIdentity, String specName, String specKey,
                           List<String> scopes, String source, @Nullable String sourceAccount, String state,
                           @Nullable String stateReason, @Nullable String verification, @Nullable Instant expiry,
                           Instant valueCreatedAt, @Nullable Instant lastReadAt, long recentReads,
                           /** Applications and workload policies reading it, active ones only. */
                           List<String> readers) {
}
