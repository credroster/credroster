package dev.credroster.notification;

import io.micronaut.data.annotation.Query;
import io.micronaut.data.jdbc.annotation.JdbcRepository;
import io.micronaut.data.model.Pageable;
import io.micronaut.data.model.query.builder.sql.Dialect;
import io.micronaut.data.repository.CrudRepository;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@JdbcRepository(dialect = Dialect.POSTGRES)
public interface NotificationDeliveryRepository extends CrudRepository<NotificationDelivery, UUID> {

    List<NotificationDelivery> findByOrganizationIdOrderByCreatedAtDesc(UUID organizationId, Pageable pageable);

    boolean existsByOrganizationIdAndRecipientAndStatusAndCreatedAtAfter(UUID organizationId, String recipient,
                                                                         NotificationDelivery.Status status,
                                                                         Instant after);

    void deleteByCreatedAtBefore(Instant before);

    /**
     * Records that an expiry threshold was announced for a credential, exchange token or admin API key. Returns 1 if
     * this call recorded it and 0 if it already was, which makes announcing it idempotent across instances.
     */
    @Query(value = """
            INSERT INTO notification_sent (id, organization_id, target_type, target_id, event, threshold, sent_at)
            VALUES (:id, :organizationId, :targetType, :targetId, :event, :threshold, :sentAt)
            ON CONFLICT (target_type, target_id, event, threshold) DO NOTHING
            """, nativeQuery = true)
    int recordSent(UUID id, UUID organizationId, String targetType, UUID targetId, String event, String threshold,
                   Instant sentAt);
}
