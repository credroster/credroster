package dev.credroster.org;

import io.micronaut.data.annotation.Query;
import io.micronaut.data.jdbc.annotation.JdbcRepository;
import io.micronaut.data.model.query.builder.sql.Dialect;
import io.micronaut.data.repository.CrudRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@JdbcRepository(dialect = Dialect.POSTGRES)
public interface OrganizationUserRepository extends CrudRepository<OrganizationUser, UUID> {

    Optional<OrganizationUser> findByOrganizationIdAndEmail(UUID organizationId, String email);

    Optional<OrganizationUser> findByIdAndOrganizationId(UUID id, UUID organizationId);

    List<OrganizationUser> findByOrganizationIdAndTypeOrderByName(UUID organizationId, UserType type);

    List<OrganizationUser> findByOrganizationIdAndTypeAndName(UUID organizationId, UserType type, String name);

    List<OrganizationUser> findByOrganizationIdOrderByName(UUID organizationId);


    /** Holds a transaction-scoped lock named {@code key}: whoever asks next waits until this transaction ends. */
    @Query(value = "SELECT 1 FROM (SELECT pg_advisory_xact_lock(hashtext(:key))) AS locked", nativeQuery = true)
    int lock(String key);
}
