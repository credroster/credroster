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

    long countBySingletonKeyAndStatus(String singletonKey, JobStatus status);

    long countByStatus(JobStatus status);
}
