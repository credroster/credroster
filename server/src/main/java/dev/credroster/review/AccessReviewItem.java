package dev.credroster.review;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.data.annotation.Id;
import io.micronaut.data.annotation.MappedEntity;

import java.time.Instant;
import java.util.UUID;

/**
 * "Does this owner still need this spec's credential?" The question is about the access (owner and spec), not one value:
 * {@code credentialId} is the value current when the review started, {@code decidedCredentialId} the one current when
 * it was answered or closed.
 */
@MappedEntity("access_review_item")
public record AccessReviewItem(
        @Id UUID id,
        UUID reviewId,
        UUID organizationId,
        UUID ownerId,
        UUID specId,
        UUID credentialId,
        @Nullable UUID decidedCredentialId,
        /** {@link ItemSnapshot} as JSON: what the reviewer was shown. */
        String snapshot,
        Status status,
        @Nullable UUID decidedBy,
        @Nullable Instant decidedAt,
        @Nullable String note,
        /** The source's answer to a revocation, why the item is GONE, or the error that stopped it. */
        @Nullable String outcome) {

    public enum Status {
        /** Not answered yet. */
        PENDING,
        /** Still needed. */
        CONFIRMED,
        /** Revoked by whoever answered. */
        REVOKED,
        /** Unanswered at the deadline, and revoked then. */
        AUTO_REVOKED,
        /** Unanswered at the deadline, and flagged then. */
        FLAGGED,
        /** The access ended before anyone answered (revoked, expired, owner offboarded). */
        GONE,
        /** Revoking it at the deadline failed. */
        ERROR,
        /** The review was cancelled before anyone answered. */
        CANCELLED;

        public boolean answerable() {
            return this == PENDING || this == CONFIRMED;
        }
    }

    public AccessReviewItem decided(Status newStatus, @Nullable UUID credential, @Nullable UUID by, Instant when,
                                    @Nullable String newNote, @Nullable String newOutcome) {
        return new AccessReviewItem(id, reviewId, organizationId, ownerId, specId, credentialId, credential, snapshot,
                newStatus, by, when, newNote, newOutcome);
    }

    /** Still pending, with why the last attempt to settle it failed. */
    public AccessReviewItem failedAttempt(String error) {
        return new AccessReviewItem(id, reviewId, organizationId, ownerId, specId, credentialId, decidedCredentialId,
                snapshot, status, decidedBy, decidedAt, note, error);
    }
}
