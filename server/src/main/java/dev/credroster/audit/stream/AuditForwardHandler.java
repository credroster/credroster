package dev.credroster.audit.stream;

import dev.credroster.job.JobContext;
import dev.credroster.job.JobHandler;
import jakarta.inject.Singleton;

import java.time.Instant;
import java.util.UUID;

/** One forwarding run for one stream, which schedules the next while the stream is enabled. */
@Singleton
public class AuditForwardHandler implements JobHandler {

    private final AuditForwarder forwarder;

    public AuditForwardHandler(AuditForwarder forwarder) {
        this.forwarder = forwarder;
    }

    @Override
    public String type() {
        return AuditForwarder.JOB;
    }

    @Override
    public void handle(JobContext context) {
        UUID streamId = UUID.fromString(context.payload());
        Instant next = forwarder.run(streamId);
        if (next != null) {
            forwarder.schedule(streamId, next);
        }
    }
}
