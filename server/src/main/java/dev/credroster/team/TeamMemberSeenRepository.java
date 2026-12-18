package dev.credroster.team;

import io.micronaut.data.jdbc.annotation.JdbcRepository;
import io.micronaut.data.model.query.builder.sql.Dialect;
import io.micronaut.data.repository.CrudRepository;

import java.util.List;
import java.util.UUID;

@JdbcRepository(dialect = Dialect.POSTGRES)
public interface TeamMemberSeenRepository extends CrudRepository<TeamMemberSeen, UUID> {

    List<TeamMemberSeen> findByTeamId(UUID teamId);

    List<TeamMemberSeen> findByUserId(UUID userId);
}
