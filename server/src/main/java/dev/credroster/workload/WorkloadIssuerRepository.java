package dev.credroster.workload;

import io.micronaut.data.jdbc.annotation.JdbcRepository;
import io.micronaut.data.model.query.builder.sql.Dialect;
import io.micronaut.data.repository.CrudRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@JdbcRepository(dialect = Dialect.POSTGRES)
public interface WorkloadIssuerRepository extends CrudRepository<WorkloadIssuer, UUID> {

    List<WorkloadIssuer> findByOrganizationIdOrderByName(UUID organizationId);

    Optional<WorkloadIssuer> findByIdAndOrganizationId(UUID id, UUID organizationId);

    Optional<WorkloadIssuer> findByOrganizationIdAndName(UUID organizationId, String name);
}
