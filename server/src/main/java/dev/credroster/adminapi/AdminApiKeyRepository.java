package dev.credroster.adminapi;

import io.micronaut.data.jdbc.annotation.JdbcRepository;
import io.micronaut.data.model.query.builder.sql.Dialect;
import io.micronaut.data.repository.CrudRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@JdbcRepository(dialect = Dialect.POSTGRES)
public interface AdminApiKeyRepository extends CrudRepository<AdminApiKey, UUID> {

    Optional<AdminApiKey> findByTokenHash(String tokenHash);

    Optional<AdminApiKey> findByIdAndOrganizationId(UUID id, UUID organizationId);

    List<AdminApiKey> findByOrganizationIdOrderByCreatedAtDesc(UUID organizationId);

    /** Keys expiring in a window, across organizations (the notification sweep). */
    List<AdminApiKey> findByRevokedAndExpiresAtBetween(boolean revoked, java.time.Instant from, java.time.Instant to);
}
