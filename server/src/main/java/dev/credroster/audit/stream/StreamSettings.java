package dev.credroster.audit.stream;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.serde.annotation.Serdeable;

import java.util.List;

/**
 * A stream's non-secret settings, stored as JSON on {@code audit_stream.settings}. HTTP streams use {@code url},
 * {@code headerName} and {@code gzip}; syslog streams {@code host}, {@code port} and {@code transport}. {@code caPem} is
 * a CA certificate to trust for a collector with a private certificate. {@code actions} and {@code minSeverity} limit
 * what is forwarded (empty and null: everything).
 */
@Serdeable
public record StreamSettings(@Nullable String url, @Nullable String headerName, @Nullable String preset,
                             boolean gzip, @Nullable String host, @Nullable Integer port, @Nullable String transport,
                             @Nullable String caPem, List<String> actions, @Nullable String minSeverity) {

    /** How a syslog stream is carried. */
    public enum Transport { TLS, TCP, UDP }
}
