package dev.credroster.review;

import dev.credroster.job.JobQueue;
import dev.credroster.job.RecurringJobHandler;
import dev.credroster.notification.NotificationDeliveryRepository;
import dev.credroster.notification.NotificationEvent;
import dev.credroster.notification.Notifications;
import io.micronaut.context.annotation.Value;
import io.micronaut.transaction.TransactionOperations;
import jakarta.inject.Singleton;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.Connection;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Reminds people who have not answered all their items, 7 days and 1 day before an open review's deadline. Each
 * reminder is sent once per review, person and threshold (recorded in {@code notification_sent}), so overlapping runs
 * on several instances do not repeat it. A threshold the review started inside is skipped: the start email just said it.
 */
@Singleton
public class AccessReviewReminderHandler extends RecurringJobHandler {

    private static final Logger LOG = LoggerFactory.getLogger(AccessReviewReminderHandler.class);

    public static final String TYPE = "access-review.remind";
    static final Duration FIRST = Duration.ofDays(7);
    static final Duration LAST = Duration.ofDays(1);

    private final AccessReviewService reviews;
    private final Notifications notifications;
    private final NotificationDeliveryRepository sent;
    private final TransactionOperations<Connection> tx;
    private final Clock clock;
    private final Duration interval;

    public AccessReviewReminderHandler(JobQueue jobs, Clock clock, AccessReviewService reviews,
                                       Notifications notifications, NotificationDeliveryRepository sent,
                                       TransactionOperations<Connection> tx,
                                       @Value("${credroster.access-reviews.remind-interval:PT6H}") Duration interval) {
        super(jobs, clock);
        this.reviews = reviews;
        this.notifications = notifications;
        this.sent = sent;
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
        for (AccessReview review : reviews.openReviews()) {
            Optional<Duration> threshold = threshold(review, now);
            if (threshold.isEmpty()) {
                continue;
            }
            for (Map.Entry<UUID, Integer> person : reviews.unansweredByPerson(review).entrySet()) {
                remind(review, threshold.get(), person.getKey(), person.getValue());
            }
        }
    }

    /** The reminder due for a review now, if any: the last one inside a day, else the first inside a week. */
    static Optional<Duration> threshold(AccessReview review, Instant now) {
        Duration left = Duration.between(now, review.deadline());
        if (left.isNegative() || left.isZero()) {
            return Optional.empty();
        }
        Duration due = left.compareTo(LAST) <= 0 ? LAST : left.compareTo(FIRST) <= 0 ? FIRST : null;
        if (due == null || !review.startedAt().isBefore(review.deadline().minus(due))) {
            return Optional.empty();
        }
        return Optional.of(due);
    }

    private void remind(AccessReview review, Duration threshold, UUID personId, int unanswered) {
        try {
            tx.executeWrite(status -> {
                if (sent.recordSent(UUID.randomUUID(), review.organizationId(), "access_review", review.id(),
                        NotificationEvent.ACCESS_REVIEW_REMINDER.name(), threshold + ":" + personId,
                        clock.instant()) > 0) {
                    notifications.accessReviewReminder(review.organizationId(), review.name(), review.deadline(),
                            personId, unanswered, review.deadlineAction() == AccessReview.DeadlineAction.REVOKE);
                }
                return null;
            });
        } catch (RuntimeException e) {
            LOG.warn("could not remind {} about review {}: {}", personId, review.id(), e.getMessage());
        }
    }
}
