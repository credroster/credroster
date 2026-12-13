package dev.credroster.source;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.data.annotation.Id;
import io.micronaut.data.annotation.MappedEntity;

import java.util.UUID;

/** Persisted form of {@link SourceSettings}; {@code settings} is a JSON object of string values. */
@MappedEntity("source_config")
public record SourceConfig(@Id UUID id, UUID organizationId, String source, @Nullable String baseUrl,
                             String settings) {
}
