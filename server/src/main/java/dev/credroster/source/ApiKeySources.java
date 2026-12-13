package dev.credroster.source;

import dev.credroster.audit.AuditAction;
import dev.credroster.audit.AuditEvent;
import dev.credroster.audit.AuditService;
import dev.credroster.common.CredrosterException;
import dev.credroster.org.Principal;
import dev.credroster.spec.CredentialSpecRepository;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.transaction.annotation.Transactional;
import jakarta.inject.Singleton;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * An organization's named API key sources. Each is an instance of {@link GenericApiKeySource} with its own
 * settings, stored as source config under the id {@code apikey:<key>} (for example {@code apikey:openai}), so specs
 * for different services are probed against different URLs. The built-in {@code apikey} source stays as it is.
 */
@Singleton
public class ApiKeySources {

    public static final String PREFIX = GenericApiKeySource.ID + ":";
    private static final Pattern KEY = Pattern.compile("[a-z0-9]([a-z0-9-]{0,38}[a-z0-9])?");

    /** A configured API key source: its id ({@code apikey:<key>}), display name and settings. */
    public record Configured(String id, String name, SourceSettings settings) {
    }

    private final SourceConfigRepository configs;
    private final SourceConfigService sourceConfig;
    private final CredentialSpecRepository specs;
    private final AuditService audit;

    public ApiKeySources(SourceConfigRepository configs, SourceConfigService sourceConfig,
                           CredentialSpecRepository specs, AuditService audit) {
        this.configs = configs;
        this.sourceConfig = sourceConfig;
        this.specs = specs;
        this.audit = audit;
    }

    public static boolean isInstance(String sourceId) {
        return sourceId != null && sourceId.startsWith(PREFIX) && sourceId.length() > PREFIX.length();
    }

    public List<Configured> list(UUID organizationId) {
        return configs.findByOrganizationIdAndSourceStartsWith(organizationId, PREFIX).stream()
                .map(c -> configured(organizationId, c.source()))
                .sorted(Comparator.comparing(Configured::name, String.CASE_INSENSITIVE_ORDER))
                .toList();
    }

    public boolean exists(UUID organizationId, String sourceId) {
        return isInstance(sourceId)
                && configs.findByOrganizationIdAndSource(organizationId, sourceId).isPresent();
    }

    public Configured get(UUID organizationId, String sourceId) {
        if (!exists(organizationId, sourceId)) {
            throw CredrosterException.notFound("source");
        }
        return configured(organizationId, sourceId);
    }

    /**
     * Adds an API key source, starting from a preset's settings or from nothing.
     *
     * @param key    the part after {@code apikey:}: lowercase letters, digits and dashes
     * @param preset a preset id from {@link ApiKeyPresets}, or null for blank settings
     */
    @Transactional
    public Configured create(Principal admin, @Nullable String key, @Nullable String name, @Nullable String preset) {
        admin.requireAdmin();
        String k = key == null ? "" : key.trim().toLowerCase(java.util.Locale.ROOT);
        if (!KEY.matcher(k).matches()) {
            throw CredrosterException.invalid("The key may use lowercase letters, digits and dashes (1-40 characters), "
                    + "for example openai or datadog-eu.");
        }
        String id = PREFIX + k;
        if (configs.findByOrganizationIdAndSource(admin.org().id(), id).isPresent()) {
            throw CredrosterException.conflict("There is already an API key source with the key " + k + ".");
        }
        Map<String, String> settings = new LinkedHashMap<>();
        String display = name == null || name.isBlank() ? null : name.trim();
        if (preset != null && !preset.isBlank()) {
            ApiKeyPresets.Preset p = ApiKeyPresets.find(preset)
                    .orElseThrow(() -> CredrosterException.invalid("Unknown preset " + preset + "."));
            settings.putAll(p.settings());
            display = display == null ? p.name() : display;
        }
        if (display == null) {
            throw CredrosterException.invalid("Give the source a name.");
        }
        Map<String, String> withName = new LinkedHashMap<>();
        withName.put("name", display);
        withName.putAll(settings);
        sourceConfig.save(admin, id, null, withName);
        audit.record(AuditEvent.of(admin.org().id(), AuditAction.API_KEY_PROVIDER_CREATED).actor(admin.user().id())
                .target("source", id).with("name", display)
                .with("preset", preset == null || preset.isBlank() ? null : preset)
                .detail(display + (preset == null || preset.isBlank() ? "" : " from preset " + preset)));
        return configured(admin.org().id(), id);
    }

    /** Removes an API key source that no spec uses. */
    @Transactional
    public void delete(Principal admin, String sourceId) {
        admin.requireAdmin();
        SourceConfig config = configs.findByOrganizationIdAndSource(admin.org().id(), sourceId)
                .filter(c -> isInstance(c.source()))
                .orElseThrow(() -> CredrosterException.notFound("source"));
        long using = specs.countByOrganizationIdAndSource(admin.org().id(), sourceId);
        if (using > 0) {
            throw CredrosterException.conflict(using + (using == 1 ? " spec uses" : " specs use")
                    + " this source. Delete or change those specs first.");
        }
        configs.delete(config);
        audit.record(AuditEvent.of(admin.org().id(), AuditAction.API_KEY_PROVIDER_DELETED).actor(admin.user().id())
                .target("source", sourceId));
    }

    private Configured configured(UUID organizationId, String sourceId) {
        SourceSettings settings = sourceConfig.get(organizationId, sourceId);
        return new Configured(sourceId, settings.value("name", sourceId.substring(PREFIX.length())), settings);
    }
}
