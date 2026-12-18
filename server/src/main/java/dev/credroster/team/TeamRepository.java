package dev.credroster.team;

import io.micronaut.data.jdbc.annotation.JdbcRepository;
import io.micronaut.data.model.query.builder.sql.Dialect;
import io.micronaut.data.repository.CrudRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@JdbcRepository(dialect = Dialect.POSTGRES)
public interface TeamRepository extends CrudRepository<Team, UUID> {

    List<Team> findByOrganizationId(UUID organizationId);

    Optional<Team> findByOrganizationIdAndClaimValue(UUID organizationId, String claimValue);

    Optional<Team> findByOrganizationIdAndKey(UUID organizationId, String key);

    Optional<Team> findByScimGroupId(UUID scimGroupId);
}
