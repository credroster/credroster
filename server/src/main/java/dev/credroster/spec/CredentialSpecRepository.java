package dev.credroster.spec;

import io.micronaut.data.jdbc.annotation.JdbcRepository;
import io.micronaut.data.model.query.builder.sql.Dialect;
import io.micronaut.data.repository.CrudRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@JdbcRepository(dialect = Dialect.POSTGRES)
public interface CredentialSpecRepository extends CrudRepository<CredentialSpec, UUID> {

    List<CredentialSpec> findByOrganizationIdOrderByName(UUID organizationId);

    Optional<CredentialSpec> findByIdAndOrganizationId(UUID id, UUID organizationId);

    Optional<CredentialSpec> findByOrganizationIdAndName(UUID organizationId, String name);

    Optional<CredentialSpec> findByOrganizationIdAndKey(UUID organizationId, String key);

    List<CredentialSpec> findByOrganizationIdAndSource(UUID organizationId, String source);

    long countByOrganizationIdAndSource(UUID organizationId, String source);
}
