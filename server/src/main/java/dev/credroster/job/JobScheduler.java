package dev.credroster.job;

import io.micronaut.context.annotation.Requires;
import io.micronaut.scheduling.annotation.Scheduled;
import jakarta.inject.Singleton;

/** Polls for due jobs. Turned off with {@code credroster.jobs.enabled=false} (tests run the runner directly). */
@Singleton
@Requires(property = "credroster.jobs.enabled", value = "true", defaultValue = "true")
public class JobScheduler {

    private final JobRunner runner;

    public JobScheduler(JobRunner runner) {
        this.runner = runner;
    }

    @Scheduled(fixedDelay = "${credroster.jobs.poll-interval:2s}", initialDelay = "5s")
    void poll() {
        runner.runDue();
    }
}
