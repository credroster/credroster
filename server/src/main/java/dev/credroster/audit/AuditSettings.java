package dev.credroster.audit;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.data.annotation.Id;
import io.micronaut.data.annotation.MappedEntity;

import java.time.Instant;
import java.util.UUID;

/**
 * How long an organization keeps its audit entries. {@code retentionDays} null means forever. No purge runs before
 * {@code purgeAfter}, so a change can be undone before anything is deleted.
 */
@MappedEntity("audit_settings")
public record AuditSettings(@Id UUID organizationId, @Nullable Integer retentionDays, @Nullable Instant purgeAfter,
                            Instant updatedAt) {
}
