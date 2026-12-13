package dev.credroster.audit;

import dev.credroster.common.CredrosterException;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.http.HttpParameters;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Builds an {@link AuditQuery} from request parameters: {@code from}, {@code to} (ISO instants, or dates meaning the
 * start of that day in UTC), {@code action} (repeated or comma separated), {@code minSeverity}, {@code actor},
 * {@code subject}, {@code person}, {@code targetType}, {@code targetId}.
 */
public final class AuditQueries {

    private AuditQueries() {
    }

    public static AuditQuery from(HttpParameters params) {
        Set<AuditAction> actions = EnumSet.noneOf(AuditAction.class);
        for (String value : params.getAll("action")) {
            for (String name : value.split(",")) {
                if (!name.isBlank()) {
                    try {
                        actions.add(AuditAction.valueOf(name.trim().toUpperCase(Locale.ROOT)));
                    } catch (IllegalArgumentException e) {
                        throw CredrosterException.invalid("Unknown action " + name.trim() + ".");
                    }
                }
            }
        }
        return new AuditQuery(instant(params.get("from"), "from"), instant(params.get("to"), "to"), actions,
                severity(params.get("minSeverity")), uuid(params.get("actor"), "actor"),
                uuid(params.get("subject"), "subject"), uuid(params.get("person"), "person"),
                blankToNull(params.get("targetType")), blankToNull(params.get("targetId")));
    }

    /** The filters as given, for the export's audit entry. */
    public static Map<String, String> describe(HttpParameters params) {
        Map<String, String> out = new LinkedHashMap<>();
        for (String name : List.of("action", "minSeverity", "actor", "subject", "person", "targetType", "targetId")) {
            List<String> values = params.getAll(name);
            if (!values.isEmpty()) {
                out.put(name, String.join(",", values));
            }
        }
        return out;
    }

    private static @Nullable Instant instant(@Nullable String value, String name) {
        String v = blankToNull(value);
        if (v == null) {
            return null;
        }
        try {
            return v.length() == 10 ? LocalDate.parse(v).atStartOfDay().toInstant(ZoneOffset.UTC) : Instant.parse(v);
        } catch (DateTimeParseException e) {
            throw CredrosterException.invalid(name + " must be a date (2026-11-25) or an instant (2026-11-25T10:00:00Z).");
        }
    }

    private static @Nullable AuditSeverity severity(@Nullable String value) {
        String v = blankToNull(value);
        if (v == null) {
            return null;
        }
        try {
            return AuditSeverity.valueOf(v.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw CredrosterException.invalid("minSeverity must be info, notice or warning.");
        }
    }

    private static @Nullable UUID uuid(@Nullable String value, String name) {
        String v = blankToNull(value);
        if (v == null) {
            return null;
        }
        try {
            return UUID.fromString(v);
        } catch (IllegalArgumentException e) {
            throw CredrosterException.invalid(name + " must be an id.");
        }
    }

    private static @Nullable String blankToNull(@Nullable String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
