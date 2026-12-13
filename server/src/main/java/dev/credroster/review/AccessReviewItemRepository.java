package dev.credroster.review;

import io.micronaut.data.annotation.Query;
import io.micronaut.data.jdbc.annotation.JdbcRepository;
import io.micronaut.data.model.query.builder.sql.Dialect;
import io.micronaut.data.repository.CrudRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@JdbcRepository(dialect = Dialect.POSTGRES)
public interface AccessReviewItemRepository extends CrudRepository<AccessReviewItem, UUID> {

    List<AccessReviewItem> findByReviewId(UUID reviewId);

    List<AccessReviewItem> findByReviewIdAndStatus(UUID reviewId, AccessReviewItem.Status status);

    List<AccessReviewItem> findByOwnerId(UUID ownerId);

    List<AccessReviewItem> findByOwnerIdAndStatus(UUID ownerId, AccessReviewItem.Status status);

    Optional<AccessReviewItem> findByIdAndOrganizationId(UUID id, UUID organizationId);

    /** Locks an item while it is answered or settled, so an owner and the deadline cannot both act on it. */
    @Query("SELECT * FROM access_review_item WHERE id = :id FOR UPDATE")
    Optional<AccessReviewItem> findByIdForUpdate(UUID id);
}
