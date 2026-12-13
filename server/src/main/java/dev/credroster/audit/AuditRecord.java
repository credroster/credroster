package dev.credroster.audit;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.serde.annotation.Serdeable;

import java.time.Instant;
import java.util.Map;

/**
 * An audit entry in the stable shape exports and streams carry ({@code schema} 1). Documented in
 * {@code docs/guide/tasks/audit.md}; SIEM parsers rely on it, so change it only by adding fields or by raising
 * {@code schema}.
 *
 * @param actor   who acted: {@code type} is person, token (an application's exchange token), workload (a trust policy),
 *                api-key, system (SCIM, access reviews), or credroster (Credroster by itself)
 * @param data    the action's structured fields; absent on entries written before they existed
 */
@Serdeable
public record AuditRecord(String id, Instant time, String organization, String action, String severity, Actor actor,
                          @Nullable Party subject, @Nullable Target target, @Nullable Map<String, Object> data,
                          @Nullable String detail, int schema) {

    public static final int SCHEMA = 1;

    @Serdeable
    public record Actor(String type, @Nullable String id, @Nullable String name) {
    }

    @Serdeable
    public record Party(String id, String name) {
    }

    @Serdeable
    public record Target(@Nullable String type, @Nullable String id) {
    }
}
