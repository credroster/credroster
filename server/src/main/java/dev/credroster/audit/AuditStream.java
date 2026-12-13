package dev.credroster.audit;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.data.annotation.Id;
import io.micronaut.data.annotation.MappedEntity;

import java.time.Instant;
import java.util.UUID;

/**
 * Where an organization's audit entries are forwarded as they happen: an HTTP endpoint (JSON lines) or a syslog
 * collector. {@code settings} is JSON ({@link StreamSettings}); secret parts are in Credroster's own secret store at
 * {@code secretRef}. The cursor is the last entry delivered.
 */
@MappedEntity("audit_stream")
public record AuditStream(
        @Id UUID id,
        UUID organizationId,
        String name,
        Kind kind,
        String settings,
        @Nullable String secretRef,
        boolean enabled,
        Instant cursorAt,
        @Nullable UUID cursorId,
        @Nullable Instant lastSuccessAt,
        @Nullable Instant failingSince,
        @Nullable String lastError,
        @Nullable UUID createdBy,
        Instant createdAt) {

    public enum Kind { HTTP, SYSLOG }

    public AuditStream delivered(Instant at, UUID id, Instant now) {
        return new AuditStream(this.id, organizationId, name, kind, settings, secretRef, enabled, at, id, now, null,
                null, createdBy, createdAt);
    }

    public AuditStream failed(String error, Instant now) {
        return new AuditStream(id, organizationId, name, kind, settings, secretRef, enabled, cursorAt, cursorId,
                lastSuccessAt, failingSince == null ? now : failingSince, error, createdBy, createdAt);
    }

    public AuditStream changed(String newName, String newSettings, @Nullable String newSecretRef,
                               boolean newEnabled) {
        return new AuditStream(id, organizationId, newName, kind, newSettings, newSecretRef, newEnabled, cursorAt,
                cursorId, lastSuccessAt, newEnabled ? failingSince : null, newEnabled ? lastError : null, createdBy,
                createdAt);
    }
}
