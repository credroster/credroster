package dev.credroster.scim;

import io.micronaut.data.jdbc.annotation.JdbcRepository;
import io.micronaut.data.model.query.builder.sql.Dialect;
import io.micronaut.data.repository.CrudRepository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

@JdbcRepository(dialect = Dialect.POSTGRES)
public interface ScimGroupMemberRepository extends CrudRepository<ScimGroupMember, UUID> {

    List<ScimGroupMember> findByGroupIdIn(Collection<UUID> groupIds);

    List<ScimGroupMember> findByUserId(UUID userId);

    void deleteByGroupId(UUID groupId);

    void deleteByUserId(UUID userId);
}
