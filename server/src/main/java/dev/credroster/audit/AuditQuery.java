package dev.credroster.audit;

import io.micronaut.core.annotation.Nullable;

import java.time.Instant;
import java.util.Set;
import java.util.UUID;

/**
 * Which audit entries to read. Every filter is optional. {@code to} is exclusive. {@code person} matches entries where
 * that user acted or was acted on. {@code minSeverity} keeps entries at that severity or above.
 */
public record AuditQuery(@Nullable Instant from, @Nullable Instant to, Set<AuditAction> actions,
                         @Nullable AuditSeverity minSeverity, @Nullable UUID actorId, @Nullable UUID subjectId,
                         @Nullable UUID person, @Nullable String targetType, @Nullable String targetId) {

    public static AuditQuery all() {
        return new AuditQuery(null, null, Set.of(), null, null, null, null, null, null);
    }

    public AuditQuery between(@Nullable Instant newFrom, @Nullable Instant newTo) {
        return new AuditQuery(newFrom, newTo, actions, minSeverity, actorId, subjectId, person, targetType, targetId);
    }
}
