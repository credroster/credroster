package dev.credroster.job;

/** Handles one job type. Throw {@link RetryLaterException} to retry with backoff; any other exception also retries. */
public interface JobHandler {

    String type();

    void handle(JobContext context);
}
