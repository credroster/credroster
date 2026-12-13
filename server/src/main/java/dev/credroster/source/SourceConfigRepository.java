package dev.credroster.source;

import io.micronaut.data.jdbc.annotation.JdbcRepository;
import io.micronaut.data.model.query.builder.sql.Dialect;
import io.micronaut.data.repository.CrudRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@JdbcRepository(dialect = Dialect.POSTGRES)
public interface SourceConfigRepository extends CrudRepository<SourceConfig, UUID> {

    Optional<SourceConfig> findByOrganizationIdAndSource(UUID organizationId, String source);

    List<SourceConfig> findByOrganizationId(UUID organizationId);

    List<SourceConfig> findByOrganizationIdAndSourceStartsWith(UUID organizationId, String prefix);
}
