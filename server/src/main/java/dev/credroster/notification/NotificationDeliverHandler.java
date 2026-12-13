package dev.credroster.notification;

import dev.credroster.job.JobContext;
import dev.credroster.job.JobHandler;
import dev.credroster.job.JobRunner;
import dev.credroster.job.RetryLaterException;
import dev.credroster.secretstore.PlatformSecrets;
import dev.credroster.secretstore.SecretValue;
import jakarta.inject.Singleton;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Sends one queued email. A delivery already sent is skipped, so a job that runs twice (an instance thought dead, its
 * job reclaimed) does not send twice. A failure is retried with the job queue's backoff; the last failure marks the
 * delivery failed and raises an admin notice, once per address, which the next email that gets through resolves.
 */
@Singleton
public class NotificationDeliverHandler implements JobHandler {

    private static final Logger LOG = LoggerFactory.getLogger(NotificationDeliverHandler.class);

    private final NotificationDeliveryRepository deliveries;
    private final NotificationSettingsRepository settings;
    private final AdminNoticeRepository notices;
    private final PlatformSecrets platform;
    private final MailSender mail;
    private final Clock clock;

    public NotificationDeliverHandler(NotificationDeliveryRepository deliveries, NotificationSettingsRepository settings,
                                      AdminNoticeRepository notices, PlatformSecrets platform, MailSender mail,
                                      Clock clock) {
        this.deliveries = deliveries;
        this.settings = settings;
        this.notices = notices;
        this.platform = platform;
        this.mail = mail;
        this.clock = clock;
    }

    @Override
    public String type() {
        return Notifier.DELIVER_JOB;
    }

    @Override
    public void handle(JobContext context) {
        NotificationDelivery delivery = deliveries.findById(UUID.fromString(context.payload())).orElse(null);
        if (delivery == null || delivery.status() != NotificationDelivery.Status.PENDING) {
            return;
        }
        NotificationSettings config = settings.findById(delivery.organizationId()).orElse(null);
        if (config == null || !config.emailConfigured()) {
            deliveries.update(delivery.failedAttempt("Email is no longer set up for this organization.",
                    context.attempt(), true));
            return;
        }
        try {
            String password = config.smtpPasswordRef() == null ? null
                    : platform.get(config.smtpPasswordRef()).map(SecretValue::reveal).orElse(null);
            mail.send(config, password, new MailSender.Mail(config.fromAddress(), config.fromName(),
                    delivery.recipient(), delivery.subject(), delivery.body()));
        } catch (RuntimeException e) {
            boolean last = context.attempt() >= JobRunner.MAX_ATTEMPTS;
            String reason = e instanceof MailSender.MailException ? e.getMessage()
                    : "could not send: " + e.getClass().getSimpleName();
            deliveries.update(delivery.failedAttempt(reason, context.attempt(), last));
            if (!last) {
                throw new RetryLaterException(reason);
            }
            LOG.warn("email {} to a notification recipient failed for good: {}", delivery.id(), reason);
            raiseFailing(delivery, reason);
            return;
        }
        Instant now = clock.instant();
        deliveries.update(delivery.sent(now, context.attempt()));
        resolveFailing(delivery, now);
    }

    private void raiseFailing(NotificationDelivery delivery, String reason) {
        if (notices.existsByOrganizationIdAndEventAndTargetTypeAndTargetIdAndResolvedAtIsNull(
                delivery.organizationId(), NotificationEvent.EMAIL_FAILING, "email", delivery.recipient())) {
            return;
        }
        notices.save(new AdminNotice(UUID.randomUUID(), delivery.organizationId(), NotificationEvent.EMAIL_FAILING,
                "email", delivery.recipient(), "Email to " + delivery.recipient() + " is failing",
                "Credroster could not send \"" + delivery.subject() + "\".\nLast error: " + reason,
                "/admin/settings/notifications", clock.instant(), null, null));
    }

    private void resolveFailing(NotificationDelivery delivery, Instant now) {
        List<AdminNotice> open = notices.findByOrganizationIdAndEventAndTargetIdAndResolvedAtIsNull(
                delivery.organizationId(), NotificationEvent.EMAIL_FAILING, delivery.recipient());
        open.forEach(n -> notices.update(n.resolved(now, null)));
    }
}
