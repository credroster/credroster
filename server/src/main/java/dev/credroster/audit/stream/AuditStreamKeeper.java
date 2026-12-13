package dev.credroster.audit.stream;

import dev.credroster.audit.AuditStream;
import dev.credroster.audit.AuditStreamRepository;
import dev.credroster.job.JobQueue;
import dev.credroster.job.RecurringJobHandler;
import jakarta.inject.Singleton;

import java.time.Clock;
import java.time.Duration;

/**
 * Every few minutes, makes sure every enabled stream has a forwarding run pending: after a restart, or if a run failed
 * for good. A no-op for streams that already have one.
 */
@Singleton
public class AuditStreamKeeper extends RecurringJobHandler {

    public static final String TYPE = "audit.forward.keeper";

    private final AuditStreamRepository streams;
    private final AuditForwarder forwarder;
    private final Clock clock;

    public AuditStreamKeeper(JobQueue jobs, Clock clock, AuditStreamRepository streams, AuditForwarder forwarder) {
        super(jobs, clock);
        this.streams = streams;
        this.forwarder = forwarder;
        this.clock = clock;
    }

    @Override
    public String type() {
        return TYPE;
    }

    @Override
    public Duration interval() {
        return Duration.ofMinutes(5);
    }

    @Override
    public void run() {
        for (AuditStream stream : streams.findByEnabled(true)) {
            forwarder.schedule(stream.id(), clock.instant());
        }
    }
}
