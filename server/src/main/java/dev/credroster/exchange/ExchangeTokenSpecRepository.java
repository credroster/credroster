package dev.credroster.exchange;

import io.micronaut.data.jdbc.annotation.JdbcRepository;
import io.micronaut.data.model.query.builder.sql.Dialect;
import io.micronaut.data.repository.CrudRepository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

@JdbcRepository(dialect = Dialect.POSTGRES)
public interface ExchangeTokenSpecRepository extends CrudRepository<ExchangeTokenSpec, UUID> {

    List<ExchangeTokenSpec> findByExchangeTokenId(UUID exchangeTokenId);

    List<ExchangeTokenSpec> findByExchangeTokenIdIn(Collection<UUID> exchangeTokenIds);

    long countBySpecId(UUID specId);
}
