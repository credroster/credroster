package dev.credroster.job;

import io.micronaut.context.annotation.Requires;
import io.micronaut.context.event.ApplicationEventListener;
import io.micronaut.runtime.server.event.ServerStartupEvent;
import io.micronaut.scheduling.annotation.Scheduled;
import jakarta.inject.Singleton;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;

/**
 * Keeps one run of every {@link RecurringJobHandler} pending: on startup, and again every hour in case a run failed for
 * good (a failed run schedules no successor). Safe on several instances at once: {@link JobQueue#enqueueOnce} adds a run
 * only if none is pending.
 */
@Singleton
@Requires(property = "credroster.jobs.enabled", value = "true", defaultValue = "true")
public class RecurringJobs implements ApplicationEventListener<ServerStartupEvent> {

    private static final Logger LOG = LoggerFactory.getLogger(RecurringJobs.class);

    private final List<RecurringJobHandler> handlers;

    public RecurringJobs(List<RecurringJobHandler> handlers) {
        this.handlers = handlers;
    }

    @Override
    public void onApplicationEvent(ServerStartupEvent event) {
        ensureAll();
    }

    @Scheduled(fixedDelay = "1h", initialDelay = "1h")
    void hourly() {
        ensureAll();
    }

    void ensureAll() {
        for (RecurringJobHandler handler : handlers) {
            try {
                handler.ensureScheduled();
            } catch (RuntimeException e) {
                LOG.warn("could not schedule recurring job {}: {}", handler.type(), e.getMessage());
            }
        }
    }
}
