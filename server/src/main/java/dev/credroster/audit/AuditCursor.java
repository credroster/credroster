package dev.credroster.audit;

import dev.credroster.common.CredrosterException;
import io.micronaut.core.annotation.Nullable;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;

/**
 * A position in the audit log: the last entry read, by {@code (createdAt, id)}. Opaque to callers (base64url), so its
 * shape can change.
 */
public record AuditCursor(Instant createdAt, UUID id) {

    public static AuditCursor of(AuditEntry entry) {
        return new AuditCursor(entry.createdAt(), entry.id());
    }

    public String encode() {
        String raw = createdAt + "|" + id;
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    /** Null for null or blank; refuses anything else that is not a cursor this server made. */
    public static @Nullable AuditCursor decode(@Nullable String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            String raw = new String(Base64.getUrlDecoder().decode(value.trim()), StandardCharsets.UTF_8);
            int bar = raw.indexOf('|');
            return new AuditCursor(Instant.parse(raw.substring(0, bar)), UUID.fromString(raw.substring(bar + 1)));
        } catch (RuntimeException e) {
            throw CredrosterException.invalid("not a valid cursor");
        }
    }
}
