package dev.credroster.credential;

import dev.credroster.job.JobContext;
import dev.credroster.job.JobHandler;
import dev.credroster.job.JobQueue;
import dev.credroster.job.RetryLaterException;
import io.micronaut.context.annotation.Value;
import jakarta.inject.Singleton;

import java.time.Clock;
import java.time.Duration;
import java.util.UUID;

@Singleton
public class ValidateCredentialHandler implements JobHandler {

    /** After this many attempts the source is treated as down: wait for the next scheduled validation instead. */
    private static final int GIVE_UP_AFTER = 4;

    private final CredentialValidator validator;
    private final JobQueue jobs;
    private final Clock clock;
    private final Duration interval;
    private final Duration pendingRetry;

    public ValidateCredentialHandler(CredentialValidator validator, JobQueue jobs, Clock clock,
                                     @Value("${credroster.validation.interval:PT6H}") Duration interval,
                                     @Value("${credroster.validation.pending-retry:PT15M}") Duration pendingRetry) {
        this.validator = validator;
        this.jobs = jobs;
        this.clock = clock;
        this.interval = interval;
        this.pendingRetry = pendingRetry;
    }

    @Override
    public String type() {
        return CredentialService.VALIDATE_JOB;
    }

    @Override
    public void handle(JobContext context) {
        CredentialValidator.Outcome outcome = validator.validate(UUID.fromString(context.payload()));
        if (outcome == CredentialValidator.Outcome.RETRY) {
            if (context.attempt() < GIVE_UP_AFTER) {
                throw new RetryLaterException("source could not be reached");
            }
            // A credential nobody has been able to check yet is tried again soon; a checked one at the usual interval.
            Duration wait = validator.stillPending(UUID.fromString(context.payload())) ? pendingRetry : interval;
            jobs.enqueue(CredentialService.VALIDATE_JOB, context.payload(), clock.instant().plus(wait));
        }
    }
}
