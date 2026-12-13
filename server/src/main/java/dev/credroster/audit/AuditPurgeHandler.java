package dev.credroster.audit;

import dev.credroster.job.JobQueue;
import dev.credroster.job.RecurringJobHandler;
import io.micronaut.context.annotation.Value;
import jakarta.inject.Singleton;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.time.Duration;

/** Once a day, deletes the audit entries each organization's retention allows (see {@link AuditRetentionService}). */
@Singleton
public class AuditPurgeHandler extends RecurringJobHandler {

    private static final Logger LOG = LoggerFactory.getLogger(AuditPurgeHandler.class);

    public static final String TYPE = "audit.purge";

    private final AuditSettingsRepository settings;
    private final AuditRetentionService retention;
    private final Duration interval;

    public AuditPurgeHandler(JobQueue jobs, Clock clock, AuditSettingsRepository settings,
                             AuditRetentionService retention,
                             @Value("${credroster.audit.purge-interval:P1D}") Duration interval) {
        super(jobs, clock);
        this.settings = settings;
        this.retention = retention;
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
        for (AuditSettings s : settings.findByRetentionDaysIsNotNull()) {
            try {
                long deleted = retention.purge(s);
                if (deleted > 0) {
                    LOG.info("deleted {} audit entries of organization {} past its retention", deleted,
                            s.organizationId());
                }
            } catch (RuntimeException e) {
                LOG.warn("could not purge audit entries of organization {}: {}", s.organizationId(), e.getMessage());
            }
        }
    }
}
