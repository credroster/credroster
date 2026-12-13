package dev.credroster.exchange;

import io.micronaut.data.annotation.Query;
import io.micronaut.data.jdbc.annotation.JdbcRepository;
import io.micronaut.data.model.query.builder.sql.Dialect;
import io.micronaut.data.repository.CrudRepository;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

@JdbcRepository(dialect = Dialect.POSTGRES)
public interface CliLoginRepository extends CrudRepository<CliLogin, UUID> {

    Optional<CliLogin> findByCodeHash(String codeHash);

    /** Marks the code used, once: 1 for the first caller, 0 for any later or concurrent one. */
    @Query("UPDATE cli_login SET used_at = :now WHERE id = :id AND used_at IS NULL")
    long markUsed(UUID id, Instant now);

    /** Codes that expired before {@code before}; they are of no further use. */
    @Query("DELETE FROM cli_login WHERE expiry < :before")
    long deleteExpired(Instant before);
}
