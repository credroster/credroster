package dev.credroster.credential;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.data.annotation.Id;
import io.micronaut.data.annotation.MappedEntity;

import java.time.Instant;
import java.util.UUID;

@MappedEntity("credential")
public record Credential(
        @Id UUID id,
        UUID organizationId,
        UUID userId,
        UUID specId,
        @Nullable String valueReference,
        CredentialState state,
        @Nullable String stateReason,
        @Nullable Verification verification,
        @Nullable String sourceSubject,
        @Nullable Instant expiry,
        @Nullable Instant lastValidatedAt,
        @Nullable String sourceRevocation,
        Instant createdAt,
        Instant updatedAt,
        /** Keyed fingerprint of the value (see FingerprintService); kept after the value is deleted. */
        @Nullable String valueFingerprint,
        /** The source destination the value may be sent to ({@link dev.credroster.source.SourceDestination}). */
        @Nullable String destination,
        /**
         * The account's name at the source (a login), shown next to {@link #sourceSubject} where that is only a numeric
         * id. Matching always uses the subject: a login can be renamed.
         */
        @Nullable String sourceAccountName) {

    public static Credential pending(UUID id, UUID organizationId, UUID userId, UUID specId, String valueReference,
                                     @Nullable String valueFingerprint, String destination,
                                     Instant now) {
        return new Credential(id, organizationId, userId, specId, valueReference, CredentialState.PENDING, null,
                null, null, null, null, null, now, now, valueFingerprint, destination, null);
    }

    public Credential validated(CredentialState newState, @Nullable String reason, @Nullable Verification verification,
                                @Nullable String subject, @Nullable Instant newExpiry, Instant now) {
        return new Credential(id, organizationId, userId, specId, valueReference, newState, reason, verification,
                subject != null ? subject : sourceSubject, newExpiry != null ? newExpiry : expiry, now,
                sourceRevocation, createdAt, now, valueFingerprint, destination, sourceAccountName);
    }

    /** Drops the value reference: used when the value has been deleted from the secret store. */
    public Credential withoutValue(CredentialState newState, @Nullable String reason, @Nullable String revocation,
                                   Instant now) {
        return new Credential(id, organizationId, userId, specId, null, newState, reason, verification,
                sourceSubject, expiry, lastValidatedAt, revocation, createdAt, now, valueFingerprint, destination, sourceAccountName);
    }

    public Credential withFingerprint(String fingerprint) {
        return new Credential(id, organizationId, userId, specId, valueReference, state, stateReason, verification,
                sourceSubject, expiry, lastValidatedAt, sourceRevocation, createdAt, updatedAt, fingerprint, destination, sourceAccountName);
    }

    public Credential withState(CredentialState newState, @Nullable String reason, @Nullable String revocation,
                                Instant now) {
        return new Credential(id, organizationId, userId, specId, valueReference, newState, reason, verification,
                sourceSubject, expiry, lastValidatedAt, revocation, createdAt, now, valueFingerprint, destination, sourceAccountName);
    }

    /** Pins the value to a source destination: Credroster sends it only there. */
    public Credential withDestination(String newDestination) {
        return new Credential(id, organizationId, userId, specId, valueReference, state, stateReason, verification,
                sourceSubject, expiry, lastValidatedAt, sourceRevocation, createdAt, updatedAt, valueFingerprint,
                newDestination, sourceAccountName);
    }

    /** Records the account's name at the source, for display. */
    public Credential withSourceAccountName(String name) {
        return new Credential(id, organizationId, userId, specId, valueReference, state, stateReason, verification,
                sourceSubject, expiry, lastValidatedAt, sourceRevocation, createdAt, updatedAt, valueFingerprint,
                destination, name);
    }

    /** The source account as people should read it ({@code alice (user 1)}), or null when it is not known. */
    @Nullable
    public String sourceAccount() {
        return accountLabel(sourceSubject, sourceAccountName);
    }

    /** {@code alice (user 1)} when the subject is an id and the name is known; otherwise the subject alone. */
    @Nullable
    public static String accountLabel(@Nullable String subject, @Nullable String name) {
        if (subject == null) {
            return null;
        }
        if (name == null || name.isBlank() || name.equals(subject)) {
            return subject;
        }
        return name + " (" + subject + ")";
    }
}
