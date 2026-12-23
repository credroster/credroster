package dev.credroster.job;

import io.micronaut.data.annotation.Query;
import io.micronaut.data.jdbc.annotation.JdbcRepository;
import io.micronaut.data.model.query.builder.sql.Dialect;
import io.micronaut.data.repository.CrudRepository;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

@JdbcRepository(dialect = Dialect.POSTGRES)
public interface JobRepository extends CrudRepository<Job, UUID> {

    /**
     * Picks the next due job, or one stuck in RUNNING since before {@code staleBefore}. SKIP LOCKED lets several
     * Credroster instances poll without handing out the same job twice. Must run in the same transaction as the
     * update that marks the job RUNNING.
     */
    @Query(value = """
            SELECT * FROM job
            WHERE (status = 'PENDING' AND run_at <= :now) OR (status = 'RUNNING' AND locked_at < :staleBefore)
            ORDER BY run_at
            LIMIT 1
            FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    Optional<Job> lockNextDue(Instant now, Instant staleBefore);

    /** Inserts a pending job unless one with the same singleton key is pending. Returns the rows inserted (0 or 1). */
    @Query(value = """
            INSERT INTO job (id, type, payload, status, run_at, attempts, locked_at, last_error, created_at, singleton_key)
            VALUES (:id, :type, :payload, 'PENDING', :runAt, 0, NULL, NULL, :createdAt, :singletonKey)
            ON CONFLICT (singleton_key) WHERE status = 'PENDING' DO NOTHING
            """, nativeQuery = true)
    int insertIfNoPending(UUID id, String type, String payload, Instant runAt, Instant createdAt, String singletonKey);

    /** Moves the pending job with this key to {@code runAt} if that is sooner. Returns the rows changed (0 or 1). */
    @Query(value = """
            UPDATE job SET run_at = LEAST(run_at, :runAt) WHERE singleton_key = :singletonKey AND status = 'PENDING'
            """, nativeQuery = true)
    int advancePending(String singletonKey, Instant runAt);

    /** Of these keys, the ones whose job is running, or pending and due by {@code now}. */
    @Query(value = """
            SELECT singleton_key FROM job
            WHERE singleton_key IN (:singletonKeys)
              AND (status = 'RUNNING' OR (status = 'PENDING' AND run_at <= :now))
            """, nativeQuery = true)
    java.util.List<String> findDueKeys(java.util.Collection<String> singletonKeys, Instant now);

    long countBySingletonKeyAndStatus(String singletonKey, JobStatus status);

    long countByStatus(JobStatus status);
}
