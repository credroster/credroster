package dev.credroster.exchange;

import io.micronaut.data.jdbc.annotation.JdbcRepository;
import io.micronaut.data.model.query.builder.sql.Dialect;
import io.micronaut.data.repository.CrudRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@JdbcRepository(dialect = Dialect.POSTGRES)
public interface CliSessionRepository extends CrudRepository<CliSession, UUID> {

    Optional<CliSession> findByTokenHash(String tokenHash);

    Optional<CliSession> findByIdAndOrganizationId(UUID id, UUID organizationId);

    List<CliSession> findByOrganizationIdAndUserIdOrderByCreatedAtDesc(UUID organizationId, UUID userId);
}
