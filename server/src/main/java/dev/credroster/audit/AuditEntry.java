package dev.credroster.audit;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.data.annotation.Id;
import io.micronaut.data.annotation.MappedEntity;
import io.micronaut.data.annotation.TypeDef;
import io.micronaut.data.model.DataType;

import java.time.Instant;
import java.util.UUID;

/**
 * Append-only record of an action. {@code actorId} is the person acting; {@code subjectId} the user acted on. Reads of
 * credentials by an application say which exchange token it used; reads by a workload say which trust policy let it in.
 * {@code data} holds the action's structured fields as JSON (see {@link AuditAction}); entries written before it existed
 * have only {@code detail}.
 */
@MappedEntity("audit_log")
public record AuditEntry(
        @Id UUID id,
        UUID organizationId,
        @Nullable UUID actorId,
        @Nullable UUID subjectId,
        @Nullable UUID exchangeTokenId,
        @Nullable UUID workloadTrustId,
        String action,
        @Nullable String targetType,
        @Nullable String targetId,
        @Nullable String detail,
        Instant createdAt,
        @Nullable @TypeDef(type = DataType.JSON) String data) {
}
