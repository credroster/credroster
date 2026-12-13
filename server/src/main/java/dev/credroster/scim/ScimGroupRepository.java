package dev.credroster.scim;

import io.micronaut.data.jdbc.annotation.JdbcRepository;
import io.micronaut.data.model.query.builder.sql.Dialect;
import io.micronaut.data.repository.CrudRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@JdbcRepository(dialect = Dialect.POSTGRES)
public interface ScimGroupRepository extends CrudRepository<ScimGroup, UUID> {

    List<ScimGroup> findByOrganizationIdOrderByDisplayName(UUID organizationId);

    Optional<ScimGroup> findByIdAndOrganizationId(UUID id, UUID organizationId);

    Optional<ScimGroup> findByOrganizationIdAndExternalId(UUID organizationId, String externalId);
}
