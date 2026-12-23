package dev.credroster.job;

import io.micronaut.transaction.annotation.Transactional;
import jakarta.inject.Singleton;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** A small durable queue in Postgres. Enqueueing joins the caller's transaction. */
@Singleton
public class JobQueue {

    static final Duration STALE_AFTER = Duration.ofMinutes(5);

    private final JobRepository repository;
    private final Clock clock;

    public JobQueue(JobRepository repository, Clock clock) {
        this.repository = repository;
        this.clock = clock;
    }

    public Job enqueue(String type, String payload, Instant runAt) {
        Instant now = clock.instant();
        return repository.save(new Job(UUID.randomUUID(), type, payload, JobStatus.PENDING, runAt, 0, null, null, now,
                null));
    }

    public Job enqueue(String type, String payload) {
        return enqueue(type, payload, clock.instant());
    }

    /**
     * Enqueues a job unless one with the same key is already pending, however many Credroster instances try at once (a
     * partial unique index on {@code singleton_key} decides). Returns whether this call added it.
     */
    public boolean enqueueOnce(String type, String key, String payload, Instant runAt) {
        return repository.insertIfNoPending(UUID.randomUUID(), type, payload, runAt, clock.instant(), key) > 0;
    }

    /**
     * Makes sure the job with this key runs by {@code runAt}: adds it if none is pending, or brings the pending one
     * forward. The job keeps one pending copy however often this is called, so a recurring job does not fork.
     */
    public void enqueueOrAdvance(String type, String key, String payload, Instant runAt) {
        if (!enqueueOnce(type, key, payload, runAt)) {
            repository.advancePending(key, runAt);
        }
    }

    /** Of these keys, the ones whose job is running or due now. */
    public java.util.Set<String> dueKeys(java.util.Collection<String> keys) {
        if (keys.isEmpty()) {
            return java.util.Set.of();
        }
        return java.util.Set.copyOf(repository.findDueKeys(keys, clock.instant()));
    }

    /** Claims the next due job and marks it RUNNING in one transaction. */
    @Transactional
    public Optional<Job> claim() {
        Instant now = clock.instant();
        return repository.lockNextDue(now, now.minus(STALE_AFTER))
                .map(job -> repository.update(job.with(JobStatus.RUNNING, job.runAt(), job.attempts() + 1, now, null)));
    }

    public void complete(Job job) {
        repository.update(job.with(JobStatus.DONE, job.runAt(), job.attempts(), null, null));
    }

    public void retryAt(Job job, Instant runAt, String error) {
        // A single-instance job whose next run is already pending (an instance that was thought dead finished it)
        // is not retried: the pending one takes over, and putting this one back would break the one-pending rule.
        if (job.singletonKey() != null
                && repository.countBySingletonKeyAndStatus(job.singletonKey(), JobStatus.PENDING) > 0) {
            fail(job, "superseded by the next run: " + error);
            return;
        }
        repository.update(job.with(JobStatus.PENDING, runAt, job.attempts(), null, error));
    }

    public void fail(Job job, String error) {
        repository.update(job.with(JobStatus.FAILED, job.runAt(), job.attempts(), null, error));
    }
}
