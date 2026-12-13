package dev.credroster.notification;

import dev.credroster.job.JobQueue;
import dev.credroster.org.Organization;
import dev.credroster.org.OrganizationService;
import dev.credroster.org.OrganizationUser;
import dev.credroster.org.UserType;
import io.micronaut.context.annotation.Value;
import io.micronaut.transaction.annotation.Transactional;
import jakarta.inject.Singleton;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Turns a {@link Notification} into what reaches people: an admin notice, and one email per recipient queued as a
 * {@code notification.deliver} job.
 *
 * <p>{@link #publish} joins the caller's transaction (or opens one), so a notification is recorded exactly when the
 * action that caused it commits, and not at all if it rolls back. Callers that change state under a row lock (the
 * credential validator) publish inside that lock's transaction, so when two instances race only the winner notifies.
 */
@Singleton
public class Notifier {

    public static final String DELIVER_JOB = "notification.deliver";

    private final NotificationSettingsRepository settings;
    private final NotificationChannelRepository channels;
    private final AdminNoticeRepository notices;
    private final NotificationDeliveryRepository deliveries;
    private final OrganizationService organizations;
    private final JobQueue jobs;
    private final Clock clock;
    private final String publicUrl;

    public Notifier(NotificationSettingsRepository settings, NotificationChannelRepository channels,
                    AdminNoticeRepository notices, NotificationDeliveryRepository deliveries,
                    OrganizationService organizations, JobQueue jobs, Clock clock,
                    @Value("${credroster.public-url:}") String publicUrl) {
        this.settings = settings;
        this.channels = channels;
        this.notices = notices;
        this.deliveries = deliveries;
        this.organizations = organizations;
        this.jobs = jobs;
        this.clock = clock;
        this.publicUrl = publicUrl == null ? "" : publicUrl.replaceAll("/+$", "");
    }

    @Transactional
    public void publish(Notification n) {
        Instant now = clock.instant();
        Organization org = organizations.get(n.organizationId());
        if (n.toAdmins()) {
            notices.save(new AdminNotice(UUID.randomUUID(), org.id(), n.event(), n.targetType(), n.targetId(),
                    n.title(), n.summary(), n.link(), now, null, null));
        }
        NotificationSettings config = settings.findById(org.id()).orElse(null);
        if (config == null || !config.emailConfigured()) {
            return;
        }
        // Address -> channel id (null for a person). One email per address even if it is reached two ways.
        Map<String, UUID> recipients = new LinkedHashMap<>();
        if (config.ownerEmails()) {
            for (UUID personId : n.people()) {
                OrganizationUser person = organizations.user(org.id(), personId);
                if (person.type() == UserType.PERSON && person.isActive() && person.email() != null
                        && !person.email().isBlank()) {
                    recipients.putIfAbsent(person.email().toLowerCase(Locale.ROOT), null);
                }
            }
        }
        if (n.toAdmins()) {
            for (NotificationChannel channel : channels.findByOrganizationIdOrderByName(org.id())) {
                if (channel.receives(n.event())) {
                    recipients.putIfAbsent(channel.address().toLowerCase(Locale.ROOT), channel.id());
                }
            }
        }
        recipients.forEach((address, channelId) -> queue(org, n, address, channelId, now));
    }

    /** Queues one email, rendered now, so a later change to names or specs does not change what was sent. */
    private void queue(Organization org, Notification n, String address, UUID channelId, Instant now) {
        String footer = channelId == null
                ? "You receive this because it is about something of yours in Credroster."
                : "You receive this because this address is a notification channel of " + org.name() + " in Credroster.";
        NotificationDelivery delivery = deliveries.save(new NotificationDelivery(UUID.randomUUID(), org.id(),
                channelId, address, n.event(), subject(org, n.title()), body(org, n, footer),
                NotificationDelivery.Status.PENDING, 0, null, now, null));
        jobs.enqueue(DELIVER_JOB, delivery.id().toString());
    }

    static String subject(Organization org, String title) {
        return "[Credroster · " + org.name() + "] " + title;
    }

    private String body(Organization org, Notification n, String footer) {
        StringBuilder text = new StringBuilder(n.title()).append("\n\n");
        n.lines().forEach(line -> text.append(line).append('\n'));
        link(n.link()).ifPresent(url -> text.append('\n').append(url).append('\n'));
        text.append("\n-- \n").append(footer).append('\n');
        return text.toString();
    }

    /** The full link, when Credroster knows its own address ({@code credroster.public-url}); emails never guess a host. */
    Optional<String> link(String path) {
        if (path == null || publicUrl.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(publicUrl + path);
    }
}
