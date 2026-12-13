package dev.credroster.review;

import dev.credroster.job.JobContext;
import dev.credroster.job.JobHandler;
import dev.credroster.job.JobRunner;
import dev.credroster.job.RetryLaterException;
import jakarta.inject.Singleton;

import java.util.UUID;

/**
 * Closes a review at its deadline. If some items could not be revoked (a source down), the job retries with the queue's
 * backoff; on the last attempt those items are marked as errors and the review closes anyway, so a broken source cannot
 * keep a review open forever.
 */
@Singleton
public class AccessReviewCloseHandler implements JobHandler {

    private final AccessReviewService reviews;

    public AccessReviewCloseHandler(AccessReviewService reviews) {
        this.reviews = reviews;
    }

    @Override
    public String type() {
        return AccessReviewService.CLOSE_JOB;
    }

    @Override
    public void handle(JobContext context) {
        boolean last = context.attempt() >= JobRunner.MAX_ATTEMPTS;
        int failures = reviews.close(UUID.fromString(context.payload()), null, last);
        if (failures > 0 && !last) {
            throw new RetryLaterException(failures + " items could not be revoked yet");
        }
    }
}
