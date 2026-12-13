package dev.credroster.adminapi;

import dev.credroster.common.CredrosterException;
import dev.credroster.org.Principal;
import dev.credroster.source.ApiKeySources;
import dev.credroster.source.SourceConfigService;
import dev.credroster.source.SourceDescriptor;
import dev.credroster.source.SourceRegistry;
import dev.credroster.source.SourceSettings;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.MediaType;
import io.micronaut.http.annotation.Body;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Delete;
import io.micronaut.http.annotation.Get;
import io.micronaut.http.annotation.PathVariable;
import io.micronaut.http.annotation.Produces;
import io.micronaut.http.annotation.Put;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.micronaut.openapi.annotation.OpenAPIGroup;
import io.micronaut.security.annotation.Secured;
import io.micronaut.security.authentication.Authentication;
import io.micronaut.serde.annotation.Serdeable;
import io.swagger.v3.oas.annotations.tags.Tag;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Credential sources over the versioned admin API, keyed by their {@code id}. A thin facade over the same services the
 * browser API uses ({@link SourceRegistry}, {@link SourceConfigService}, {@link ApiKeySources}). Two kinds share the
 * surface: the <b>built-in</b> sources (github, gitlab, gitea…), which are reconfigured but never created or deleted,
 * and <b>API-key</b> sources ({@code apikey:<key>}), which are created, reconfigured and deleted. Only non-secret
 * configuration lives here (base URL, probe URL, auth scheme); the credential values Credroster keeps for a source's
 * accounts are never source config and never pass through this API.
 */
@Tag(name = "Admin API (v1)")
@OpenAPIGroup("admin-v1")
@Controller("/api/v1/admin/sources")
@Secured(AdminApiKeyService.ROLE)
@ExecuteOn(TaskExecutors.BLOCKING)
@Produces(MediaType.APPLICATION_JSON)
public class V1SourcesController {

    /** A source as the versioned API returns it: {@code type} is "builtin" or "apikey". */
    @Serdeable
    public record SourceView(String id, String name, String type, @Nullable String baseUrl,
                             Map<String, String> settings) {
    }

    /** The desired configuration of a source. {@code name} applies only when creating an API-key source. */
    @Serdeable
    public record SourceUpsert(@Nullable String name, @Nullable String baseUrl, @Nullable Map<String, String> settings) {
    }

    private final AdminApiPrincipals principals;
    private final SourceRegistry sources;
    private final SourceConfigService sourceConfig;
    private final ApiKeySources apiKeySources;

    public V1SourcesController(AdminApiPrincipals principals, SourceRegistry sources, SourceConfigService sourceConfig,
                               ApiKeySources apiKeySources) {
        this.principals = principals;
        this.sources = sources;
        this.sourceConfig = sourceConfig;
        this.apiKeySources = apiKeySources;
    }

    @Get
    public List<SourceView> list(Authentication authentication) {
        Principal admin = principals.resolve(authentication);
        List<SourceView> all = new ArrayList<>();
        sources.descriptors().forEach(d -> all.add(builtInView(admin, d)));
        apiKeySources.list(admin.org().id()).forEach(c -> all.add(apiKeyView(c)));
        return all;
    }

    @Get("/{id}")
    public SourceView get(Authentication authentication, @PathVariable String id) {
        Principal admin = principals.resolve(authentication);
        return find(admin, id).orElseThrow(() -> CredrosterException.notFound("source"));
    }

    /**
     * Configures a source. For a built-in source, sets its base URL and settings. For an API-key source
     * ({@code apikey:<key>}), creates it if new, then saves its settings. The source kind cannot be changed.
     */
    @Put("/{id}")
    public SourceView put(Authentication authentication, @PathVariable String id, @Body SourceUpsert body) {
        Principal admin = principals.resolve(authentication);
        Map<String, String> settings = clean(body.settings());
        if (ApiKeySources.isInstance(id)) {
            if (!apiKeySources.exists(admin.org().id(), id)) {
                apiKeySources.create(admin, id.substring(ApiKeySources.PREFIX.length()), blankToNull(body.name()), null);
            }
            // sourceConfig.save replaces all config values, and the display name is kept among them, so carry it along
            // (the new name when given, otherwise the current one) instead of dropping it.
            String name = blankToNull(body.name());
            if (name == null) {
                name = apiKeySources.get(admin.org().id(), id).name();
            }
            Map<String, String> values = new LinkedHashMap<>(settings);
            values.put("name", name);
            sourceConfig.save(admin, id, null, values);
            return find(admin, id).orElseThrow(() -> CredrosterException.notFound("source"));
        }
        if (!isBuiltIn(id)) {
            throw CredrosterException.notFound("source");
        }
        sourceConfig.save(admin, id, blankToNull(body.baseUrl()), settings);
        return builtInView(admin, descriptor(id));
    }

    /** Idempotent for API-key sources; a built-in source cannot be deleted (409). */
    @Delete("/{id}")
    public HttpResponse<?> delete(Authentication authentication, @PathVariable String id) {
        Principal admin = principals.resolve(authentication);
        if (ApiKeySources.isInstance(id)) {
            if (apiKeySources.exists(admin.org().id(), id)) {
                apiKeySources.delete(admin, id);
            }
            return HttpResponse.noContent();
        }
        if (isBuiltIn(id)) {
            throw CredrosterException.conflict("a built-in source cannot be deleted; it can only be reconfigured");
        }
        throw CredrosterException.notFound("source");
    }

    private Optional<SourceView> find(Principal admin, String id) {
        if (ApiKeySources.isInstance(id)) {
            if (!apiKeySources.exists(admin.org().id(), id)) {
                return Optional.empty();
            }
            return Optional.of(apiKeyView(apiKeySources.get(admin.org().id(), id)));
        }
        return sources.descriptors().stream().filter(d -> d.id().equals(id)).findFirst()
                .map(d -> builtInView(admin, d));
    }

    private SourceView builtInView(Principal admin, SourceDescriptor descriptor) {
        SourceSettings settings = sourceConfig.get(admin.org().id(), descriptor.id());
        return new SourceView(descriptor.id(), descriptor.displayName(), "builtin", settings.baseUrl(),
                settings.values());
    }

    private boolean isBuiltIn(String id) {
        return sources.descriptors().stream().anyMatch(d -> d.id().equals(id));
    }

    private SourceDescriptor descriptor(String id) {
        return sources.descriptors().stream().filter(d -> d.id().equals(id)).findFirst()
                .orElseThrow(() -> CredrosterException.notFound("source"));
    }

    private static SourceView apiKeyView(ApiKeySources.Configured c) {
        Map<String, String> settings = new LinkedHashMap<>(c.settings().values());
        settings.remove("name"); // the display name is exposed as its own field, not as a setting
        return new SourceView(c.id(), c.name(), "apikey", null, settings);
    }

    private static Map<String, String> clean(@Nullable Map<String, String> settings) {
        Map<String, String> values = new LinkedHashMap<>();
        if (settings != null) {
            settings.forEach((k, v) -> {
                if (k != null && !k.isBlank()) {
                    values.put(k.trim(), v == null ? "" : v.trim());
                }
            });
        }
        return values;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
