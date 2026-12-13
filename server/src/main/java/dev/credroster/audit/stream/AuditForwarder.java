package dev.credroster.audit.stream;

import dev.credroster.audit.AuditAction;
import dev.credroster.audit.AuditCursor;
import dev.credroster.audit.AuditExportService;
import dev.credroster.audit.AuditFormatter;
import dev.credroster.audit.AuditQuery;
import dev.credroster.audit.AuditReader;
import dev.credroster.audit.AuditRecord;
import dev.credroster.audit.AuditSeverity;
import dev.credroster.audit.AuditStream;
import dev.credroster.audit.AuditStreamRepository;
import dev.credroster.job.JobQueue;
import dev.credroster.notification.AdminNotice;
import dev.credroster.notification.AdminNoticeRepository;
import dev.credroster.notification.NotificationDeliveryRepository;
import dev.credroster.notification.NotificationEvent;
import dev.credroster.notification.Notifications;
import dev.credroster.org.Organization;
import dev.credroster.org.OrganizationService;
import dev.credroster.secretstore.PlatformSecrets;
import dev.credroster.secretstore.SecretValue;
import io.micronaut.context.annotation.Value;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.serde.ObjectMapper;
import jakarta.inject.Singleton;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * Forwards an organization's audit entries to one stream, oldest first, from the stream's cursor.
 *
 * <ul>
 *   <li><b>Settle window.</b> Only entries older than {@code credroster.audit.forward-settle} (30 seconds) are sent. An
 *       entry's time is when it was built, not when its transaction committed; waiting lets slow transactions commit
 *       before the cursor passes their entries.</li>
 *   <li><b>At least once.</b> The cursor moves after the receiver accepts a batch. A crash in between resends the batch;
 *       each record carries its id, so a SIEM can drop duplicates.</li>
 *   <li><b>Several instances.</b> One job per stream (a singleton key), and the cursor moves by compare-and-set, so
 *       two runs that overlap cannot both advance it.</li>
 *   <li><b>Failures</b> leave the cursor, record the error, back off (up to five minutes), and after an hour raise an
 *       admin notice once; the next delivery resolves it.</li>
 * </ul>
 */
@Singleton
public class AuditForwarder {

    private static final Logger LOG = LoggerFactory.getLogger(AuditForwarder.class);

    public static final String JOB = "audit.forward";
    static final Duration MAX_BACKOFF = Duration.ofMinutes(5);
    static final Duration FAILING_NOTICE_AFTER = Duration.ofHours(1);

    private final AuditStreamRepository streams;
    private final AuditReader reader;
    private final AuditFormatter formatter;
    private final AuditExportService exports;
    private final OrganizationService organizations;
    private final PlatformSecrets platform;
    private final HttpStreamSender http;
    private final SyslogStreamSender syslog;
    private final Notifications notifications;
    private final AdminNoticeRepository notices;
    private final NotificationDeliveryRepository sent;
    private final JobQueue jobs;
    private final ObjectMapper json;
    private final Clock clock;
    private final Duration settle;
    private final Duration interval;
    private final Duration budget;
    private final int batch;

    public AuditForwarder(AuditStreamRepository streams, AuditReader reader, AuditFormatter formatter,
                          AuditExportService exports, OrganizationService organizations, PlatformSecrets platform,
                          HttpStreamSender http, SyslogStreamSender syslog, Notifications notifications,
                          AdminNoticeRepository notices, NotificationDeliveryRepository sent, JobQueue jobs,
                          ObjectMapper json, Clock clock,
                          @Value("${credroster.audit.forward-settle:PT30S}") Duration settle,
                          @Value("${credroster.audit.forward-interval:PT10S}") Duration interval,
                          @Value("${credroster.audit.forward-budget:PT30S}") Duration budget,
                          @Value("${credroster.audit.forward-batch:500}") int batch) {
        this.streams = streams;
        this.reader = reader;
        this.formatter = formatter;
        this.exports = exports;
        this.organizations = organizations;
        this.platform = platform;
        this.http = http;
        this.syslog = syslog;
        this.notifications = notifications;
        this.notices = notices;
        this.sent = sent;
        this.jobs = jobs;
        this.json = json;
        this.clock = clock;
        this.settle = settle;
        this.interval = interval;
        this.budget = budget;
        this.batch = batch;
    }

    /** Makes sure a run for this stream is pending, due at {@code at} if none was. */
    public void schedule(UUID streamId, Instant at) {
        jobs.enqueueOnce(JOB, JOB + ":" + streamId, streamId.toString(), at);
    }

    /**
     * Sends what is due, in batches, until caught up or the time budget is spent. Returns when the next run should be,
     * or null when the stream is gone or disabled.
     */
    public @Nullable Instant run(UUID streamId) {
        AuditStream stream = streams.findById(streamId).orElse(null);
        if (stream == null || !stream.enabled()) {
            return null;
        }
        Organization org = organizations.get(stream.organizationId());
        StreamSettings settings = settings(stream);
        AuditFormatter.Names names = formatter.names(org);
        Instant deadline = clock.instant().plus(budget);
        while (true) {
            Instant settled = clock.instant().minus(settle);
            if (!stream.cursorAt().isBefore(settled)) {
                break;
            }
            AuditReader.Page page = reader.page(org.id(), query(stream, settings, settled), cursor(stream), batch,
                    true);
            if (!page.entries().isEmpty()) {
                List<AuditRecord> records = names.format(page.entries());
                try {
                    deliver(stream, settings, records);
                } catch (StreamSender.StreamException e) {
                    return failed(stream, e.getMessage());
                }
            }
            AuditCursor next = page.next() != null ? page.next()
                    : page.entries().isEmpty() ? null : AuditCursor.of(page.entries().getLast());
            if (next == null) {
                break;
            }
            Instant now = clock.instant();
            if (streams.advance(stream.id(), stream.cursorAt(), stream.cursorId(), next.createdAt(), next.id(),
                    now) == 0) {
                // Another run moved the cursor meanwhile; it carries on from there.
                return now.plus(interval);
            }
            stream = stream.delivered(next.createdAt(), next.id(), now);
            resolveFailing(stream);
            if (page.next() == null || clock.instant().isAfter(deadline)) {
                break;
            }
        }
        return clock.instant().plus(interval);
    }

    /** Sends records to the stream now (used for the test record). */
    public void deliver(AuditStream stream, List<AuditRecord> records) throws StreamSender.StreamException {
        deliver(stream, settings(stream), records);
    }

    private void deliver(AuditStream stream, StreamSettings settings, List<AuditRecord> records)
            throws StreamSender.StreamException {
        String header = stream.secretRef() == null ? null
                : platform.get(stream.secretRef()).map(SecretValue::reveal).orElse(null);
        List<String> lines = records.stream().map(exports::line).toList();
        (stream.kind() == AuditStream.Kind.HTTP ? http : syslog).send(settings, header, records, lines);
    }

    private Instant failed(AuditStream stream, String error) {
        Instant now = clock.instant();
        streams.markFailed(stream.id(), now, error);
        Instant since = stream.failingSince() == null ? now : stream.failingSince();
        LOG.info("audit stream {} could not deliver: {}", stream.id(), error);
        if (!since.isAfter(now.minus(FAILING_NOTICE_AFTER))) {
            // Once per run of failures: the key is when it started failing.
            if (sent.recordSent(UUID.randomUUID(), stream.organizationId(), "audit_stream", stream.id(),
                    NotificationEvent.AUDIT_STREAM_FAILING.name(), since.toString(), now) > 0) {
                notifications.auditStreamFailing(stream.organizationId(), stream.id(), stream.name(), since, error);
            }
        }
        Duration failing = Duration.between(since, now);
        Duration wait = failing.compareTo(interval) < 0 ? interval
                : failing.compareTo(MAX_BACKOFF) > 0 ? MAX_BACKOFF : failing;
        return now.plus(wait);
    }

    private void resolveFailing(AuditStream stream) {
        for (AdminNotice notice : notices.findByOrganizationIdAndEventAndTargetIdAndResolvedAtIsNull(
                stream.organizationId(), NotificationEvent.AUDIT_STREAM_FAILING, stream.id().toString())) {
            notices.update(notice.resolved(clock.instant(), null));
        }
    }

    /** The stream's filters, up to the settled time. A new stream's cursor has no id: it starts at its time. */
    private static AuditQuery query(AuditStream stream, StreamSettings settings, Instant settled) {
        Set<AuditAction> actions = settings.actions().isEmpty() ? Set.of() : EnumSet.copyOf(
                settings.actions().stream().map(AuditAction::valueOf).toList());
        AuditSeverity min = settings.minSeverity() == null ? null
                : AuditSeverity.valueOf(settings.minSeverity().toUpperCase(Locale.ROOT));
        return new AuditQuery(stream.cursorId() == null ? stream.cursorAt() : null, settled, actions, min, null, null,
                null, null, null);
    }

    private static @Nullable AuditCursor cursor(AuditStream stream) {
        return stream.cursorId() == null ? null : new AuditCursor(stream.cursorAt(), stream.cursorId());
    }

    private StreamSettings settings(AuditStream stream) {
        try {
            return json.readValue(stream.settings(), StreamSettings.class);
        } catch (IOException e) {
            throw new IllegalStateException("unreadable settings on audit stream " + stream.id(), e);
        }
    }
}
