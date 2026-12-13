package dev.credroster.session;

import dev.credroster.job.JobQueue;
import dev.credroster.job.RecurringJobHandler;
import io.micronaut.context.annotation.Value;
import jakarta.inject.Singleton;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.time.Duration;

/** Deletes browser sessions that have ended (absolute or idle), so the table holds only live ones. */
@Singleton
public class BrowserSessionPurgeHandler extends RecurringJobHandler {

    private static final Logger LOG = LoggerFactory.getLogger(BrowserSessionPurgeHandler.class);

    public static final String TYPE = "session.purge";

    private final JdbcSessionStore store;
    private final Duration interval;

    public BrowserSessionPurgeHandler(JobQueue jobs, Clock clock, JdbcSessionStore store,
                                      @Value("${credroster.session.purge-interval:PT1H}") Duration interval) {
        super(jobs, clock);
        this.store = store;
        this.interval = interval;
    }

    @Override
    public String type() {
        return TYPE;
    }

    @Override
    public Duration interval() {
        return interval;
    }

    @Override
    public void run() {
        long deleted = store.purgeExpired();
        if (deleted > 0) {
            LOG.info("deleted {} ended browser sessions", deleted);
        }
    }
}
