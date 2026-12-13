package dev.credroster.source;

import io.micronaut.core.annotation.Nullable;

import java.util.Map;

/** An organization's configuration for one source, e.g. a GitHub Enterprise base URL. */
public record SourceSettings(String source, @Nullable String baseUrl, Map<String, String> values) {

    public static SourceSettings empty(String source) {
        return new SourceSettings(source, null, Map.of());
    }

    public String value(String key, String fallback) {
        String v = values.get(key);
        return v == null || v.isBlank() ? fallback : v;
    }
}
