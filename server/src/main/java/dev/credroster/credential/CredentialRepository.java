package dev.credroster.credential;

import io.micronaut.data.annotation.Query;
import io.micronaut.data.jdbc.annotation.JdbcRepository;
import io.micronaut.data.model.query.builder.sql.Dialect;
import io.micronaut.data.repository.CrudRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@JdbcRepository(dialect = Dialect.POSTGRES)
public interface CredentialRepository extends CrudRepository<Credential, UUID> {

    Optional<Credential> findByIdAndOrganizationId(UUID id, UUID organizationId);

    List<Credential> findByOrganizationIdAndUserIdOrderByCreatedAtDesc(UUID organizationId, UUID userId);

    List<Credential> findByUserIdAndSpecIdAndStateOrderByCreatedAtDesc(UUID userId, UUID specId,
                                                                       CredentialState state);

    List<Credential> findByUserId(UUID userId);

    List<Credential> findByOrganizationIdAndSourceSubjectAndStateIn(UUID organizationId, String sourceSubject,
                                                                   java.util.Collection<CredentialState> states);

    List<Credential> findByOrganizationIdAndValueFingerprint(UUID organizationId, String valueFingerprint);

    /** All of a person's values for one spec. */
    List<Credential> findByUserIdAndSpecId(UUID userId, UUID specId);

    /** Reads and locks the row until the transaction ends, so two writers cannot overwrite each other's change. */
    /** Live credentials expiring in a window, across organizations (the notification sweep). */
    List<Credential> findByStateInAndExpiryBetween(java.util.Collection<CredentialState> states, java.time.Instant from,
                                                   java.time.Instant to);

    @Query("SELECT * FROM credential WHERE id = :id FOR UPDATE")
    Optional<Credential> findByIdForUpdate(UUID id);

    /** Sets only the destination column, so a concurrent full-row write of another field cannot clobber it. */
    @Query("UPDATE credential SET destination = :destination WHERE id = :id")
    void updateDestination(UUID id, String destination);

    /** Credentials from before destinations were recorded, to pin at start. */
    List<Credential> findByDestinationIsNull();

    /** The credentials of these specs in these states, for telling owners that a source's address changed. */
    List<Credential> findBySpecIdInAndStateIn(java.util.Collection<UUID> specIds,
                                              java.util.Collection<CredentialState> states);

    long countBySpecId(UUID specId);

    /** How many of a spec's credentials are in one of the given states. */
    long countBySpecIdAndStateIn(UUID specId, java.util.Collection<CredentialState> states);

    /** Credentials whose value is held in the organization's secret store. */
    long countByOrganizationIdAndValueReferenceIsNotNull(UUID organizationId);
}
