package dev.credroster.audit;

import io.micronaut.data.annotation.Query;
import io.micronaut.data.jdbc.annotation.JdbcRepository;
import io.micronaut.data.model.query.builder.sql.Dialect;
import io.micronaut.data.repository.CrudRepository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@JdbcRepository(dialect = Dialect.POSTGRES)
public interface AuditStreamRepository extends CrudRepository<AuditStream, UUID> {

    List<AuditStream> findByOrganizationIdOrderByName(UUID organizationId);

    List<AuditStream> findByOrganizationIdAndEnabled(UUID organizationId, boolean enabled);

    List<AuditStream> findByEnabled(boolean enabled);

    Optional<AuditStream> findByIdAndOrganizationId(UUID id, UUID organizationId);

    Optional<AuditStream> findByOrganizationIdAndName(UUID organizationId, String name);

    /**
     * Advances the cursor only if it is still where the caller read it, so two forwarders that overlap (a run thought
     * stale and reclaimed) cannot both move it. Returns 1 if this call moved it.
     */
    @Query(value = """
            UPDATE audit_stream
            SET cursor_at = :newAt, cursor_id = :newId, last_success_at = :now, failing_since = NULL, last_error = NULL
            WHERE id = :id AND cursor_at = :oldAt AND cursor_id IS NOT DISTINCT FROM :oldId
            """, nativeQuery = true)
    int advance(UUID id, Instant oldAt, @io.micronaut.core.annotation.Nullable UUID oldId, Instant newAt, UUID newId,
                Instant now);

    /** Records a failed delivery without touching the cursor: the first failure of a run of them sets failing_since. */
    @Query(value = """
            UPDATE audit_stream SET failing_since = COALESCE(failing_since, :now), last_error = :error WHERE id = :id
            """, nativeQuery = true)
    int markFailed(UUID id, Instant now, String error);
}
