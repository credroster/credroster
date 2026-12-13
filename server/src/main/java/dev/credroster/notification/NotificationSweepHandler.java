package dev.credroster.notification;

import dev.credroster.adminapi.AdminApiKey;
import dev.credroster.adminapi.AdminApiKeyRepository;
import dev.credroster.credential.Credential;
import dev.credroster.credential.CredentialRepository;
import dev.credroster.credential.CredentialState;
import dev.credroster.exchange.ExchangeToken;
import dev.credroster.exchange.ExchangeTokenRepository;
import dev.credroster.exchange.TokenStatus;
import dev.credroster.job.JobQueue;
import dev.credroster.job.RecurringJobHandler;
import io.micronaut.context.annotation.Value;
import io.micronaut.transaction.TransactionOperations;
import jakarta.inject.Singleton;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.Connection;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumSet;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * The daily notification sweep, across all organizations:
 *
 * <ul>
 *   <li>announces credentials, exchange tokens and admin API keys that expire within 14 days, and again within 3;</li>
 *   <li>resolves admin notices that no longer need attention (an expiring credential that was replaced, a degraded one
 *       that is active again, a token or key that was revoked);</li>
 *   <li>deletes email delivery records older than 90 days.</li>
 * </ul>
 *
 * Each threshold is announced once: it is recorded in {@code notification_sent} in the same transaction that publishes
 * it, and only the run whose insert succeeds publishes, so overlapping runs on several instances do not repeat it.
 */
@Singleton
public class NotificationSweepHandler extends RecurringJobHandler {

    private static final Logger LOG = LoggerFactory.getLogger(NotificationSweepHandler.class);

    public static final String TYPE = "notification.sweep";
    static final Duration FIRST = Duration.ofDays(14);
    static final Duration SECOND = Duration.ofDays(3);
    static final Duration KEEP_DELIVERIES = Duration.ofDays(90);
    private static final Set<CredentialState> LIVE = EnumSet.of(CredentialState.ACTIVE, CredentialState.DEGRADED);

    private final CredentialRepository credentials;
    private final ExchangeTokenRepository tokens;
    private final AdminApiKeyRepository apiKeys;
    private final NotificationDeliveryRepository deliveries;
    private final AdminNoticeRepository notices;
    private final Notifications notifications;
    private final TransactionOperations<Connection> tx;
    private final Clock clock;
    private final Duration interval;

    public NotificationSweepHandler(JobQueue jobs, Clock clock, CredentialRepository credentials,
                                    ExchangeTokenRepository tokens, AdminApiKeyRepository apiKeys,
                                    NotificationDeliveryRepository deliveries, AdminNoticeRepository notices,
                                    Notifications notifications, TransactionOperations<Connection> tx,
                                    @Value("${credroster.notifications.sweep-interval:P1D}") Duration interval) {
        super(jobs, clock);
        this.credentials = credentials;
        this.tokens = tokens;
        this.apiKeys = apiKeys;
        this.deliveries = deliveries;
        this.notices = notices;
        this.notifications = notifications;
        this.tx = tx;
        this.clock = clock;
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
        Instant now = clock.instant();
        Instant horizon = now.plus(FIRST);
        for (Credential c : credentials.findByStateInAndExpiryBetween(LIVE, now, horizon)) {
            // A person submitting a value that is already close to expiring should hear about it, so credentials
            // are announced whenever they are first seen inside a threshold.
            threshold(c.expiry(), now).ifPresent(t -> announce(c.organizationId(), "credential", c.id(),
                    NotificationEvent.CREDENTIAL_EXPIRING, t, () -> notifications.credentialExpiring(c, label(t))));
        }
        for (ExchangeToken t : tokens.findByStatusAndExpiryBetween(TokenStatus.ACTIVE, now, horizon)) {
            threshold(t.expiry(), now).filter(d -> madeBefore(t.createdAt(), t.expiry(), d)).ifPresent(d -> announce(
                    t.organizationId(), "exchange_token", t.id(), NotificationEvent.EXCHANGE_TOKEN_EXPIRING, d,
                    () -> notifications.exchangeTokenExpiring(t, label(d))));
        }
        for (AdminApiKey k : apiKeys.findByRevokedAndExpiresAtBetween(false, now, horizon)) {
            threshold(k.expiresAt(), now).filter(d -> madeBefore(k.createdAt(), k.expiresAt(), d)).ifPresent(d ->
                    announce(k.organizationId(), "admin_api_key", k.id(), NotificationEvent.ADMIN_API_KEY_EXPIRING, d,
                            () -> notifications.adminApiKeyExpiring(k, label(d))));
        }
        resolveNotices(now);
        deliveries.deleteByCreatedAtBefore(now.minus(KEEP_DELIVERIES));
    }

    /** The threshold an expiry is inside, if any: 3 days, else 14. */
    static Optional<Duration> threshold(Instant expiry, Instant now) {
        Duration left = Duration.between(now, expiry);
        if (left.isNegative() || left.isZero()) {
            return Optional.empty();
        }
        if (left.compareTo(SECOND) <= 0) {
            return Optional.of(SECOND);
        }
        return left.compareTo(FIRST) <= 0 ? Optional.of(FIRST) : Optional.empty();
    }

    /**
     * Whether something was made before it entered the threshold. A token that lives two days is not "expiring within
     * 3 days" the moment it is created, so short-lived tokens and keys are not announced at all.
     */
    static boolean madeBefore(Instant createdAt, Instant expiry, Duration threshold) {
        return createdAt.isBefore(expiry.minus(threshold));
    }

    static String label(Duration threshold) {
        return threshold.toDays() + " days";
    }

    private void announce(UUID organizationId, String targetType, UUID targetId, NotificationEvent event,
                          Duration threshold, Runnable publish) {
        try {
            tx.executeWrite(status -> {
                if (deliveries.recordSent(UUID.randomUUID(), organizationId, targetType, targetId, event.name(),
                        threshold.toString(), clock.instant()) > 0) {
                    publish.run();
                }
                return null;
            });
        } catch (RuntimeException e) {
            // One item that cannot be announced must not stop the others; it is tried again on the next run.
            LOG.warn("could not announce {} for {} {}: {}", event, targetType, targetId, e.getMessage());
        }
    }

    /** Resolves notices whose target no longer needs attention. Offboarding and leak notices are dismissed by hand. */
    private void resolveNotices(Instant now) {
        for (AdminNotice notice : notices.findByResolvedAtIsNull()) {
            if (notice.targetId() == null || notice.targetType() == null) {
                continue;
            }
            boolean done;
            try {
                UUID id = UUID.fromString(notice.targetId());
                done = switch (notice.targetType()) {
                    case "credential" -> credentialSettled(notice, id, now);
                    case "exchange_token" -> tokens.findById(id).map(t -> t.status() == TokenStatus.REVOKED)
                            .orElse(true);
                    case "admin_api_key" -> apiKeys.findById(id).map(AdminApiKey::revoked).orElse(true);
                    default -> false;
                };
            } catch (IllegalArgumentException notAnId) {
                continue;
            }
            if (done) {
                notices.update(notice.resolved(now, null));
            }
        }
    }

    private boolean credentialSettled(AdminNotice notice, UUID id, Instant now) {
        Credential c = credentials.findById(id).orElse(null);
        if (c == null) {
            return true;
        }
        return switch (notice.event()) {
            // Replaced, revoked or renewed.
            case CREDENTIAL_EXPIRING -> !LIVE.contains(c.state()) || c.expiry() == null
                    || c.expiry().isAfter(now.plus(FIRST));
            case CREDENTIAL_DEGRADED -> c.state() != CredentialState.DEGRADED;
            // A newer value of the same spec passed its check.
            case CREDENTIAL_EXPIRED, CREDENTIAL_REVOKED_AT_SOURCE, CREDENTIAL_REJECTED ->
                    credentials.findByUserIdAndSpecId(c.userId(), c.specId()).stream()
                            .anyMatch(o -> o.state() == CredentialState.ACTIVE && o.createdAt().isAfter(c.createdAt()));
            default -> false;
        };
    }
}
