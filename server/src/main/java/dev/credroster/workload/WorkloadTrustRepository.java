package dev.credroster.workload;

import io.micronaut.data.jdbc.annotation.JdbcRepository;
import io.micronaut.data.model.query.builder.sql.Dialect;
import io.micronaut.data.repository.CrudRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@JdbcRepository(dialect = Dialect.POSTGRES)
public interface WorkloadTrustRepository extends CrudRepository<WorkloadTrust, UUID> {

    List<WorkloadTrust> findByOrganizationIdOrderByName(UUID organizationId);

    List<WorkloadTrust> findByOrganizationIdAndUserId(UUID organizationId, UUID userId);

    List<WorkloadTrust> findByOrganizationIdAndIssuerAndEnabled(UUID organizationId, String issuer, boolean enabled);

    /** Whether the issuer is trusted at all, checked before verifying so an unknown issuer's keys are never fetched. */
    boolean existsByOrganizationIdAndIssuerAndEnabled(UUID organizationId, String issuer, boolean enabled);

    /** The candidates for a token: enabled policies on its issuer whose audience the token actually carries. */
    List<WorkloadTrust> findByOrganizationIdAndIssuerAndEnabledAndAudienceIn(UUID organizationId, String issuer,
                                                                            boolean enabled,
                                                                            java.util.Collection<String> audiences);

    Optional<WorkloadTrust> findByIdAndOrganizationId(UUID id, UUID organizationId);

    Optional<WorkloadTrust> findByOrganizationIdAndName(UUID organizationId, String name);
}
