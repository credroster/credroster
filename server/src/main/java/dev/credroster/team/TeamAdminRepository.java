package dev.credroster.team;

import io.micronaut.data.jdbc.annotation.JdbcRepository;
import io.micronaut.data.model.query.builder.sql.Dialect;
import io.micronaut.data.repository.CrudRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@JdbcRepository(dialect = Dialect.POSTGRES)
public interface TeamAdminRepository extends CrudRepository<TeamAdmin, UUID> {

    List<TeamAdmin> findByTeamId(UUID teamId);

    List<TeamAdmin> findByUserId(UUID userId);

    Optional<TeamAdmin> findByTeamIdAndUserId(UUID teamId, UUID userId);
}
