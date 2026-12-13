package dev.credroster.audit;

import io.micronaut.data.annotation.Query;
import io.micronaut.data.jdbc.annotation.JdbcRepository;
import io.micronaut.data.model.Page;
import io.micronaut.data.model.Pageable;
import io.micronaut.data.model.query.builder.sql.Dialect;
import io.micronaut.data.repository.CrudRepository;

import java.util.List;
import java.util.UUID;

@JdbcRepository(dialect = Dialect.POSTGRES)
public interface AuditRepository extends CrudRepository<AuditEntry, UUID> {

    Page<AuditEntry> findByOrganizationIdOrderByCreatedAtDesc(UUID organizationId, Pageable pageable);

    List<AuditEntry> findByOrganizationIdAndSubjectIdOrderByCreatedAtDesc(UUID organizationId, UUID subjectId);

    List<AuditEntry> findByOrganizationIdAndActorIdOrderByCreatedAtDesc(UUID organizationId, UUID actorId);

    /** Deletes up to 10,000 of an organization's entries older than {@code before}, oldest first. Returns how many. */
    @Query(value = """
            DELETE FROM audit_log WHERE id IN (
                SELECT id FROM audit_log WHERE organization_id = :organizationId AND created_at < :before
                ORDER BY created_at LIMIT 10000)
            """, nativeQuery = true)
    int deleteBatch(UUID organizationId, java.time.Instant before);

    /** The oldest entry kept, if any. */
    @Query(value = "SELECT min(created_at) FROM audit_log WHERE organization_id = :organizationId", nativeQuery = true)
    java.util.Optional<java.time.Instant> oldest(UUID organizationId);
}
