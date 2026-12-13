package dev.credroster.session;

import io.micronaut.data.annotation.Query;
import io.micronaut.data.jdbc.annotation.JdbcRepository;
import io.micronaut.data.model.query.builder.sql.Dialect;
import io.micronaut.data.repository.CrudRepository;

import java.time.Instant;

@JdbcRepository(dialect = Dialect.POSTGRES)
public interface BrowserSessionRepository extends CrudRepository<BrowserSession, String> {

    @Query("UPDATE browser_session SET last_seen_at = :at WHERE id_hash = :idHash")
    long touch(String idHash, Instant at);

    @Query("DELETE FROM browser_session WHERE email = :email")
    long deleteByEmail(String email);

    /** Sessions past their absolute end, or idle since before {@code idleBefore}. */
    @Query("DELETE FROM browser_session WHERE expires_at <= :now OR last_seen_at <= :idleBefore")
    long deleteExpired(Instant now, Instant idleBefore);

    long countByEmail(String email);
}
