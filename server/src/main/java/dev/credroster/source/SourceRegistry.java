package dev.credroster.source;

import dev.credroster.common.CredrosterException;
import jakarta.inject.Singleton;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

@Singleton
public class SourceRegistry {

    private final Map<String, CredentialSource> sources;

    public SourceRegistry(List<CredentialSource> sources) {
        this.sources = sources.stream()
                .collect(Collectors.toMap(p -> p.descriptor().id(), Function.identity()));
    }

    /**
     * The adapter for a source id. Named API key sources ({@code apikey:<key>}) all use the API key adapter, with
     * their own settings; whether one exists in an organization is {@link ApiKeySources}' business.
     */
    public CredentialSource get(String id) {
        CredentialSource source = sources.get(ApiKeySources.isInstance(id) ? GenericApiKeySource.ID : id);
        if (source == null) {
            throw CredrosterException.invalid("unknown source: " + id);
        }
        return source;
    }

    public List<SourceDescriptor> descriptors() {
        return sources.values().stream().map(CredentialSource::descriptor)
                .sorted(java.util.Comparator.comparing(SourceDescriptor::displayName)).toList();
    }
}
