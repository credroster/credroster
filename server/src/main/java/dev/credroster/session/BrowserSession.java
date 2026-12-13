package dev.credroster.session;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.data.annotation.Id;
import io.micronaut.data.annotation.MappedEntity;
import io.micronaut.data.annotation.TypeDef;
import io.micronaut.data.model.DataType;

import java.time.Instant;

/**
 * A browser session as stored: the hash of the id the browser holds, whose it is, and what the session carries (the
 * signed-in {@code Authentication}), as JSON. See {@link JdbcSessionStore}.
 */
@MappedEntity("browser_session")
public record BrowserSession(
        @Id String idHash,
        @Nullable String email,
        @TypeDef(type = DataType.JSON) String attributes,
        Instant createdAt,
        Instant lastSeenAt,
        Instant expiresAt) {
}
