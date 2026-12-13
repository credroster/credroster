package dev.credroster.offboarding;

import io.micronaut.data.jdbc.annotation.JdbcRepository;
import io.micronaut.data.model.query.builder.sql.Dialect;
import io.micronaut.data.repository.CrudRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@JdbcRepository(dialect = Dialect.POSTGRES)
public interface OffboardingRepository extends CrudRepository<Offboarding, UUID> {

    List<Offboarding> findByOrganizationIdOrderByStartedAtDesc(UUID organizationId);

    List<Offboarding> findByOrganizationIdAndUserIdOrderByStartedAtDesc(UUID organizationId, UUID userId);

    Optional<Offboarding> findByIdAndOrganizationId(UUID id, UUID organizationId);
}
