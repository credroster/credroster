package dev.credroster.credential;

import dev.credroster.job.JobQueue;
import jakarta.inject.Singleton;

import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Schedules a credential's checks with its source. Each credential has at most one pending check job (keyed by its id),
 * so asking for a check now brings the scheduled one forward instead of starting a second recurring chain.
 */
@Singleton
public class CredentialChecks {

    private final JobQueue jobs;
    private final Clock clock;

    public CredentialChecks(JobQueue jobs, Clock clock) {
        this.jobs = jobs;
        this.clock = clock;
    }

    static String key(UUID credentialId) {
        return CredentialService.VALIDATE_JOB + ":" + credentialId;
    }

    /** Checks the credential as soon as a job runner is free (within seconds). Joins the caller's transaction. */
    public void checkNow(UUID credentialId) {
        jobs.enqueueOrAdvance(CredentialService.VALIDATE_JOB, key(credentialId), credentialId.toString(),
                clock.instant());
    }

    /** Schedules the next check, unless one is already pending (for example one somebody asked for meanwhile). */
    public void scheduleNext(UUID credentialId, Instant at) {
        jobs.enqueueOnce(CredentialService.VALIDATE_JOB, key(credentialId), credentialId.toString(), at);
    }

    /** Of these credentials, the ones being checked now or waiting for a runner to check them. */
    public Set<UUID> checking(Collection<UUID> credentialIds) {
        Map<String, UUID> byKey = credentialIds.stream().distinct()
                .collect(Collectors.toMap(CredentialChecks::key, Function.identity()));
        return jobs.dueKeys(byKey.keySet()).stream().map(byKey::get).collect(Collectors.toUnmodifiableSet());
    }
}
