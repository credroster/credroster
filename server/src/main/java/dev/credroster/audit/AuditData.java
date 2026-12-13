package dev.credroster.audit;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.json.JsonMapper;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;

/** Reads an entry's {@code data} JSON back into fields. */
final class AuditData {

    private static final JsonMapper JSON = JsonMapper.createDefault();

    private AuditData() {
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> parse(@Nullable String data) {
        if (data == null || data.isBlank()) {
            return Map.of();
        }
        try {
            return JSON.readValue(data, LinkedHashMap.class);
        } catch (IOException e) {
            return Map.of();
        }
    }
}
