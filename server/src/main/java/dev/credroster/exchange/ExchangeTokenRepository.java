package dev.credroster.exchange;

import io.micronaut.data.jdbc.annotation.JdbcRepository;
import io.micronaut.data.model.query.builder.sql.Dialect;
import io.micronaut.data.repository.CrudRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@JdbcRepository(dialect = Dialect.POSTGRES)
public interface ExchangeTokenRepository extends CrudRepository<ExchangeToken, UUID> {

    Optional<ExchangeToken> findByTokenHash(String tokenHash);

    Optional<ExchangeToken> findByIdAndOrganizationId(UUID id, UUID organizationId);

    List<ExchangeToken> findByOrganizationIdAndUserIdOrderByCreatedAtDesc(UUID organizationId, UUID userId);

    /** Tokens of a status expiring in a window, across organizations (the notification sweep). */
    List<ExchangeToken> findByStatusAndExpiryBetween(TokenStatus status, java.time.Instant from, java.time.Instant to);
}
