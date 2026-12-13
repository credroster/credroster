package dev.credroster.audit;

import io.micronaut.core.annotation.Nullable;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * An audit entry being built. Who acted is a person ({@link #actor}), an application's exchange token ({@link #token})
 * or a workload's trust policy ({@link #workload}), or nobody when Credroster acted by itself. {@link #with} adds a
 * structured field, which must be one the action declares; {@link #detail} is the human sentence the Audit page shows.
 */
public final class AuditEvent {

    final UUID organizationId;
    final AuditAction action;
    UUID actorId;
    UUID subjectId;
    UUID exchangeTokenId;
    UUID workloadTrustId;
    String targetType;
    String targetId;
    String detail;
    final Map<String, Object> data = new LinkedHashMap<>();

    private AuditEvent(UUID organizationId, AuditAction action) {
        this.organizationId = organizationId;
        this.action = action;
    }

    public static AuditEvent of(UUID organizationId, AuditAction action) {
        return new AuditEvent(organizationId, action);
    }

    /** The person acting, if any. */
    public AuditEvent actor(@Nullable UUID id) {
        this.actorId = id;
        return this;
    }

    /** The person or identity acted on, if any. */
    public AuditEvent subject(@Nullable UUID id) {
        this.subjectId = id;
        return this;
    }

    /** An application acting with this exchange token. */
    public AuditEvent token(UUID id) {
        this.exchangeTokenId = id;
        return this;
    }

    /** A workload acting through this trust policy. */
    public AuditEvent workload(UUID id) {
        this.workloadTrustId = id;
        return this;
    }

    public AuditEvent target(@Nullable String type, @Nullable Object id) {
        this.targetType = type;
        this.targetId = id == null ? null : id.toString();
        return this;
    }

    /**
     * A structured field. Values are strings, numbers, booleans, or lists and maps of those. Never a secret: no
     * credential value, fingerprint, token or password. A null value is left out.
     *
     * @throws IllegalArgumentException if the action does not declare the field
     */
    public AuditEvent with(String field, @Nullable Object value) {
        if (!action.fields().contains(field)) {
            throw new IllegalArgumentException(action + " does not record a field named " + field);
        }
        if (value != null) {
            data.put(field, value instanceof Enum<?> e ? e.name() : value);
        }
        return this;
    }

    /** The sentence the Audit page shows. */
    public AuditEvent detail(@Nullable String text) {
        this.detail = text;
        return this;
    }
}
