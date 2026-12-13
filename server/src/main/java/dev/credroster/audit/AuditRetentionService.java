package dev.credroster.audit;

import dev.credroster.common.CredrosterException;
import dev.credroster.org.Principal;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.transaction.annotation.Transactional;
import jakarta.inject.Singleton;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.Optional;
import java.util.UUID;

/**
 * How long an organization keeps its audit entries, and deleting older ones. Forever by default; when set, at least 90
 * days, because Credroster itself reads recent entries (who read a credential in the last 30 days). Deleting never
 * goes past an entry an enabled audit stream has not delivered yet, and does not start until a day after a change.
 */
@Singleton
public class AuditRetentionService {

    public static final int MIN_DAYS = 90;
    public static final int MAX_DAYS = 3650;
    static final Duration GRACE = Duration.ofDays(1);

    /**
     * The settings and what the next purge would do.
     *
     * @param retentionDays null for forever
     * @param cutoff        entries before this go at the next purge; null when nothing is deleted
     * @param heldBackBy    the stream whose undelivered entries keep the cutoff earlier, if any
     * @param toDelete      how many entries the next purge deletes
     */
    public record View(@Nullable Integer retentionDays, @Nullable Instant purgeAfter, @Nullable Instant cutoff,
                       @Nullable String heldBackBy, long toDelete, @Nullable Instant oldestEntry) {
    }

    /** The cutoff for one organization, and the stream that held it back, if one did. */
    record Cutoff(Instant at, @Nullable AuditStream heldBy) {
    }

    private final AuditSettingsRepository settings;
    private final AuditStreamRepository streams;
    private final AuditRepository entries;
    private final AuditReader reader;
    private final AuditService audit;
    private final Clock clock;

    public AuditRetentionService(AuditSettingsRepository settings, AuditStreamRepository streams,
                                 AuditRepository entries, AuditReader reader, AuditService audit, Clock clock) {
        this.settings = settings;
        this.streams = streams;
        this.entries = entries;
        this.reader = reader;
        this.audit = audit;
        this.clock = clock;
    }

    public View view(Principal admin) {
        admin.requireAdmin();
        AuditSettings current = current(admin.org().id());
        Optional<Cutoff> cutoff = cutoff(current, clock.instant());
        return new View(current.retentionDays(), current.purgeAfter(), cutoff.map(Cutoff::at).orElse(null),
                cutoff.map(Cutoff::heldBy).map(AuditStream::name).orElse(null),
                cutoff.map(c -> reader.countBefore(admin.org().id(), c.at())).orElse(0L),
                entries.oldest(admin.org().id()).orElse(null));
    }

    /** Sets the retention in days, or forever with null. A change takes effect a day later. */
    @Transactional
    public View save(Principal admin, @Nullable Integer retentionDays) {
        admin.requireAdmin();
        if (retentionDays != null && (retentionDays < MIN_DAYS || retentionDays > MAX_DAYS)) {
            throw CredrosterException.invalid("Keep audit entries for at least " + MIN_DAYS + " days (and at most "
                    + MAX_DAYS + "), or forever.");
        }
        UUID orgId = admin.org().id();
        AuditSettings current = current(orgId);
        if (java.util.Objects.equals(current.retentionDays(), retentionDays)) {
            return view(admin);
        }
        Instant now = clock.instant();
        AuditSettings saved = new AuditSettings(orgId, retentionDays, retentionDays == null ? null : now.plus(GRACE),
                now);
        if (settings.existsById(orgId)) {
            settings.update(saved);
        } else {
            settings.save(saved);
        }
        audit.record(AuditEvent.of(orgId, AuditAction.AUDIT_RETENTION_UPDATED).actor(admin.user().id())
                .target("organization", orgId).with("from", current.retentionDays()).with("to", retentionDays)
                .detail(describe(current.retentionDays()) + " -> " + describe(retentionDays)));
        return view(admin);
    }

    /** Deletes what one organization's retention allows, in batches. Returns how many entries were deleted. */
    long purge(AuditSettings s) {
        Instant now = clock.instant();
        Optional<Cutoff> cutoff = cutoff(s, now);
        if (cutoff.isEmpty()) {
            return 0;
        }
        long deleted = 0;
        int batch;
        do {
            batch = entries.deleteBatch(s.organizationId(), cutoff.get().at());
            deleted += batch;
        } while (batch > 0);
        if (deleted > 0) {
            audit.record(AuditEvent.of(s.organizationId(), AuditAction.AUDIT_PURGED)
                    .with("cutoff", cutoff.get().at().toString()).with("deleted", deleted)
                    .detail(deleted + " entries before " + cutoff.get().at()
                            + (cutoff.get().heldBy() == null ? "" : ", held back by stream " + cutoff.get().heldBy()
                            .name())));
        }
        return deleted;
    }

    /**
     * What may be deleted now: nothing while retention is forever or a change is in its grace day; otherwise entries
     * older than the retention, but never one an enabled stream has not delivered.
     */
    Optional<Cutoff> cutoff(AuditSettings s, Instant now) {
        if (s.retentionDays() == null || (s.purgeAfter() != null && now.isBefore(s.purgeAfter()))) {
            return Optional.empty();
        }
        Instant cutoff = now.minus(Duration.ofDays(s.retentionDays()));
        Optional<AuditStream> behind = streams.findByOrganizationIdAndEnabled(s.organizationId(), true).stream()
                .min(Comparator.comparing(AuditStream::cursorAt));
        if (behind.isPresent() && behind.get().cursorAt().isBefore(cutoff)) {
            return Optional.of(new Cutoff(behind.get().cursorAt(), behind.get()));
        }
        return Optional.of(new Cutoff(cutoff, null));
    }

    private AuditSettings current(UUID orgId) {
        return settings.findById(orgId).orElseGet(() -> new AuditSettings(orgId, null, null, clock.instant()));
    }

    private static String describe(@Nullable Integer days) {
        return days == null ? "forever" : days + " days";
    }
}
