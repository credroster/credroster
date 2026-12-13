package dev.credroster.job;

import jakarta.inject.Singleton;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Claims due jobs and dispatches them to handlers. Failed jobs retry with exponential backoff, then fail. */
@Singleton
public class JobRunner {

    private static final Logger LOG = LoggerFactory.getLogger(JobRunner.class);
    public static final int MAX_ATTEMPTS = 5;
    private static final int MAX_JOBS_PER_RUN = 100;

    private final JobQueue queue;
    private final Map<String, JobHandler> handlers;
    private final Clock clock;

    public JobRunner(JobQueue queue, List<JobHandler> handlers, Clock clock) {
        this.queue = queue;
        this.handlers = handlers.stream().collect(Collectors.toMap(JobHandler::type, Function.identity()));
        this.clock = clock;
    }

    /** Runs due jobs until none are left (or a cap is reached). Returns how many ran. */
    public int runDue() {
        int ran = 0;
        while (ran < MAX_JOBS_PER_RUN) {
            Optional<Job> claimed = queue.claim();
            if (claimed.isEmpty()) {
                break;
            }
            run(claimed.get());
            ran++;
        }
        return ran;
    }

    private void run(Job job) {
        JobHandler handler = handlers.get(job.type());
        if (handler == null) {
            queue.fail(job, "no handler for job type " + job.type());
            return;
        }
        try {
            handler.handle(new JobContext(job.id(), job.payload(), job.attempts()));
            queue.complete(job);
        } catch (RuntimeException e) {
            if (job.attempts() >= MAX_ATTEMPTS) {
                LOG.warn("job {} ({}) failed permanently: {}", job.id(), job.type(), e.getMessage());
                queue.fail(job, String.valueOf(e.getMessage()));
            } else {
                Duration backoff = Duration.ofSeconds(30L << (job.attempts() - 1));
                LOG.info("job {} ({}) will retry in {}: {}", job.id(), job.type(), backoff, e.getMessage());
                queue.retryAt(job, clock.instant().plus(backoff), String.valueOf(e.getMessage()));
            }
        }
    }
}
