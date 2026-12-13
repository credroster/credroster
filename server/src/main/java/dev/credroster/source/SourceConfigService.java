package dev.credroster.source;

import io.micronaut.context.event.ApplicationEventPublisher;
import java.util.List;

import dev.credroster.audit.AuditAction;
import dev.credroster.audit.AuditEvent;
import dev.credroster.audit.AuditService;
import dev.credroster.common.CredrosterException;
import dev.credroster.org.Principal;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.serde.ObjectMapper;
import io.micronaut.transaction.annotation.Transactional;
import jakarta.inject.Singleton;

import java.io.IOException;
import java.util.Map;
import java.util.UUID;

@Singleton
public class SourceConfigService {

    private final SourceConfigRepository repository;
    private final SourceRegistry registry;
    private final OutboundUrlGuard guard;
    private final AuditService audit;
    private final ObjectMapper json;
    private final ApplicationEventPublisher<SourceDestinationChanged> events;

    public SourceConfigService(SourceConfigRepository repository, SourceRegistry registry,
                                 OutboundUrlGuard guard, AuditService audit, ObjectMapper json,
                                 ApplicationEventPublisher<SourceDestinationChanged> events) {
        this.events = events;
        this.repository = repository;
        this.registry = registry;
        this.guard = guard;
        this.audit = audit;
        this.json = json;
    }

    public SourceSettings get(UUID organizationId, String source) {
        return repository.findByOrganizationIdAndSource(organizationId, source).map(this::toSettings)
                .orElseGet(() -> SourceSettings.empty(source));
    }

    @Transactional
    public void save(Principal admin, String source, @Nullable String baseUrl, Map<String, String> values) {
        admin.requireAdmin();
        registry.get(source);
        String url = baseUrl == null || baseUrl.isBlank() ? null : baseUrl.trim();
        try {
            if (url != null) {
                guard.check(url);
            }
            for (Map.Entry<String, String> e : values.entrySet()) {
                if (e.getKey().endsWith("Url") && e.getValue() != null && !e.getValue().isBlank()) {
                    guard.check(e.getValue());
                }
            }
        } catch (IllegalArgumentException e) {
            throw CredrosterException.invalid(e.getMessage());
        }
        String settings;
        try {
            settings = json.writeValueAsString(values);
        } catch (IOException e) {
            throw CredrosterException.invalid("settings could not be saved");
        }
        String before = SourceDestination.fingerprint(get(admin.org().id(), source));
        UUID id = repository.findByOrganizationIdAndSource(admin.org().id(), source)
                .map(SourceConfig::id).orElseGet(UUID::randomUUID);
        SourceConfig config = new SourceConfig(id, admin.org().id(), source, url, settings);
        if (repository.existsById(id)) {
            repository.update(config);
        } else {
            repository.save(config);
        }
        SourceSettings saved = get(admin.org().id(), source);
        String after = SourceDestination.fingerprint(saved);
        boolean moved = !after.equals(before);
        audit.record(AuditEvent.of(admin.org().id(), AuditAction.PROVIDER_CONFIG_SAVED).actor(admin.user().id())
                .target("source", source).with("baseUrl", url).with("destinationChanged", moved)
                .detail((url == null ? "" : url) + (moved ? " (address changed)" : "")));
        if (moved) {
            String name = saved.value("name", registry.get(source).descriptor().displayName());
            events.publishEvent(new SourceDestinationChanged(admin.org().id(), source, name, after,
                    List.copyOf(SourceDestination.hosts(saved))));
        }
    }

    @SuppressWarnings("unchecked")
    private SourceSettings toSettings(SourceConfig config) {
        try {
            Map<String, String> values = json.readValue(config.settings(), Map.class);
            return new SourceSettings(config.source(), config.baseUrl(), values);
        } catch (IOException e) {
            return new SourceSettings(config.source(), config.baseUrl(), Map.of());
        }
    }
}
