package dev.credroster.notification;

import io.micronaut.data.jdbc.annotation.JdbcRepository;
import io.micronaut.data.model.query.builder.sql.Dialect;
import io.micronaut.data.repository.CrudRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@JdbcRepository(dialect = Dialect.POSTGRES)
public interface AdminNoticeRepository extends CrudRepository<AdminNotice, UUID> {

    List<AdminNotice> findByOrganizationIdAndResolvedAtIsNullOrderByCreatedAtDesc(UUID organizationId);

    List<AdminNotice> findByResolvedAtIsNull();

    long countByOrganizationIdAndResolvedAtIsNull(UUID organizationId);

    boolean existsByOrganizationIdAndEventAndTargetTypeAndTargetIdAndResolvedAtIsNull(UUID organizationId,
                                                                                     NotificationEvent event,
                                                                                     String targetType,
                                                                                     String targetId);

    Optional<AdminNotice> findByIdAndOrganizationId(UUID id, UUID organizationId);

    List<AdminNotice> findByOrganizationIdAndEventAndTargetIdAndResolvedAtIsNull(UUID organizationId,
                                                                               NotificationEvent event,
                                                                               String targetId);
}
