package dev.credroster.review;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.data.annotation.Id;
import io.micronaut.data.annotation.MappedEntity;

import java.time.Instant;
import java.util.UUID;

/** An access review: which credentials it covers, its deadline, what happens then, and how it ended. */
@MappedEntity("access_review")
public record AccessReview(
        @Id UUID id,
        UUID organizationId,
        String name,
        Scope scope,
        /** The source a {@link Scope#SOURCE} review covers. */
        @Nullable String scopeSource,
        Instant deadline,
        DeadlineAction deadlineAction,
        Status status,
        UUID startedBy,
        Instant startedAt,
        /** Who closed or cancelled it; null when the deadline closed it. */
        @Nullable UUID closedBy,
        @Nullable Instant closedAt,
        /** {@link ReviewSummary} as JSON, written at close. */
        @Nullable String summary) {

    public enum Scope { ALL, SOURCE }

    /** What happens to unanswered items at the deadline. */
    public enum DeadlineAction { REVOKE, FLAG }

    public enum Status { OPEN, CLOSED, CANCELLED }

    public boolean open() {
        return status == Status.OPEN;
    }

    /** Whether this review covers credentials of a spec with this source. */
    public boolean covers(String source) {
        return scope == Scope.ALL || source.equals(scopeSource);
    }

    /** Whether two reviews could ask about the same credential. */
    public boolean overlaps(Scope otherScope, @Nullable String otherSource) {
        return scope == Scope.ALL || otherScope == Scope.ALL || java.util.Objects.equals(scopeSource, otherSource);
    }

    public AccessReview ended(Status newStatus, @Nullable UUID by, Instant when, @Nullable String newSummary) {
        return new AccessReview(id, organizationId, name, scope, scopeSource, deadline, deadlineAction, newStatus,
                startedBy, startedAt, by, when, newSummary);
    }
}
