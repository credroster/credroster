package dev.credroster.notification;

import io.micronaut.data.jdbc.annotation.JdbcRepository;
import io.micronaut.data.model.query.builder.sql.Dialect;
import io.micronaut.data.repository.CrudRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@JdbcRepository(dialect = Dialect.POSTGRES)
public interface NotificationChannelRepository extends CrudRepository<NotificationChannel, UUID> {

    List<NotificationChannel> findByOrganizationIdOrderByName(UUID organizationId);

    Optional<NotificationChannel> findByIdAndOrganizationId(UUID id, UUID organizationId);

    boolean existsByOrganizationIdAndName(UUID organizationId, String name);
}
