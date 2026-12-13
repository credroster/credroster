package dev.credroster.exchange;

import dev.credroster.audit.AuditEntry;
import io.micronaut.data.annotation.Query;
import io.micronaut.data.jdbc.annotation.JdbcRepository;
import io.micronaut.data.model.query.builder.sql.Dialect;
import io.micronaut.data.repository.GenericRepository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

/**
 * Reads of credentials through exchange tokens, counted from the audit log ({@code CREDENTIAL_READ} entries name the
 * token and the credential). Grouped by spec rather than credential, so reads survive a value being replaced.
 */
@JdbcRepository(dialect = Dialect.POSTGRES)
public interface TokenReadsRepository extends GenericRepository<AuditEntry, UUID> {

    @Query(value = """
            SELECT a.exchange_token_id AS exchange_token_id,
                   c.spec_id AS spec_id,
                   count(*) FILTER (WHERE a.created_at >= :since) AS recent_reads,
                   max(a.created_at) AS last_read_at
            FROM audit_log a
            JOIN credential c ON c.id::text = a.target_id
            WHERE a.organization_id = :organizationId
              AND a.action = 'CREDENTIAL_READ'
              AND a.exchange_token_id IN (:tokenIds)
            GROUP BY a.exchange_token_id, c.spec_id
            """, nativeQuery = true)
    List<TokenReads> readsByToken(UUID organizationId, Collection<UUID> tokenIds, Instant since);

    /** The same for workloads: reads are recorded against the trust policy that let the workload in. */
    @Query(value = """
            SELECT a.workload_trust_id AS workload_trust_id,
                   c.spec_id AS spec_id,
                   count(*) FILTER (WHERE a.created_at >= :since) AS recent_reads,
                   max(a.created_at) AS last_read_at
            FROM audit_log a
            JOIN credential c ON c.id::text = a.target_id
            WHERE a.organization_id = :organizationId
              AND a.action = 'CREDENTIAL_READ'
              AND a.workload_trust_id IN (:policyIds)
            GROUP BY a.workload_trust_id, c.spec_id
            """, nativeQuery = true)
    List<PolicyReads> readsByPolicy(UUID organizationId, Collection<UUID> policyIds, Instant since);
}
