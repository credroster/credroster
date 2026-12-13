package dev.credroster.job;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.data.annotation.Id;
import io.micronaut.data.annotation.MappedEntity;

import java.time.Instant;
import java.util.UUID;

@MappedEntity("job")
public record Job(
        @Id UUID id,
        String type,
        String payload,
        JobStatus status,
        Instant runAt,
        int attempts,
        @Nullable Instant lockedAt,
        @Nullable String lastError,
        Instant createdAt,
        /** Set for jobs that must exist once: at most one PENDING job has a given key (see JobQueue#enqueueOnce). */
        @Nullable String singletonKey) {

    public Job with(JobStatus newStatus, Instant newRunAt, int newAttempts, @Nullable Instant newLockedAt,
                    @Nullable String error) {
        return new Job(id, type, payload, newStatus, newRunAt, newAttempts, newLockedAt, error, createdAt,
                singletonKey);
    }
}
