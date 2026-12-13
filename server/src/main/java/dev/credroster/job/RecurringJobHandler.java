package dev.credroster.job;

import java.time.Clock;
import java.time.Duration;

/**
 * A job that runs on a schedule, once across all Credroster instances. Each run, when it succeeds, enqueues the next
 * with {@link JobQueue#enqueueOnce}, keyed by its type, so only one run is ever pending; {@link RecurringJobs} makes sure
 * one exists. A run that fails is retried by {@link JobRunner} like any job.
 *
 * <p>Runs must be idempotent: a run reclaimed as stale can overlap the next one for a moment.
 */
public abstract class RecurringJobHandler implements JobHandler {

    private final JobQueue jobs;
    private final Clock clock;

    protected RecurringJobHandler(JobQueue jobs, Clock clock) {
        this.jobs = jobs;
        this.clock = clock;
    }

    /** How long after a run finishes the next one is due. */
    public abstract Duration interval();

    /** One run. */
    protected abstract void run();

    @Override
    public final void handle(JobContext context) {
        run();
        scheduleNext();
    }

    /** Enqueues the next run unless one is already pending. */
    public void scheduleNext() {
        jobs.enqueueOnce(type(), type(), "", clock.instant().plus(interval()));
    }

    /** Makes sure a run is pending, due now if none was. */
    void ensureScheduled() {
        jobs.enqueueOnce(type(), type(), "", clock.instant());
    }
}
