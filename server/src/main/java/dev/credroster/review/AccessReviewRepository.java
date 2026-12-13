package dev.credroster.review;

import io.micronaut.data.jdbc.annotation.JdbcRepository;
import io.micronaut.data.model.query.builder.sql.Dialect;
import io.micronaut.data.repository.CrudRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@JdbcRepository(dialect = Dialect.POSTGRES)
public interface AccessReviewRepository extends CrudRepository<AccessReview, UUID> {

    List<AccessReview> findByOrganizationIdOrderByStartedAtDesc(UUID organizationId);

    List<AccessReview> findByOrganizationIdAndStatus(UUID organizationId, AccessReview.Status status);

    List<AccessReview> findByStatus(AccessReview.Status status);

    List<AccessReview> findByIdIn(Collection<UUID> ids);

    Optional<AccessReview> findByIdAndOrganizationId(UUID id, UUID organizationId);
}
