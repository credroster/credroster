package dev.credroster.adminapi;

import dev.credroster.adminapi.V1Dtos.SpecUpsert;
import dev.credroster.adminapi.V1Dtos.SpecView;
import dev.credroster.common.CredrosterException;
import dev.credroster.org.Principal;
import dev.credroster.spec.CredentialSpec;
import dev.credroster.spec.CredentialSpecService;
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
import io.swagger.v3.oas.annotations.tags.Tag;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Credential specs over the versioned admin API, keyed by their natural {@code key} so Terraform can find, create,
 * replace and delete them declaratively. A thin facade over {@link CredentialSpecService} — the same service the
 * browser API's {@code SpecsApiController} uses — with its own stable DTOs ({@link V1Dtos}). The source adapter checks,
 * name/key uniqueness and the 409 when a spec in use is deleted all come from that service unchanged.
 */
@Tag(name = "Admin API (v1)")
@OpenAPIGroup("admin-v1")
@Controller("/api/v1/admin/specs")
@Secured(AdminApiKeyService.ROLE)
@ExecuteOn(TaskExecutors.BLOCKING)
@Produces(MediaType.APPLICATION_JSON)
public class V1SpecsController {

    private final AdminApiPrincipals principals;
    private final CredentialSpecService specs;

    public V1SpecsController(AdminApiPrincipals principals, CredentialSpecService specs) {
        this.principals = principals;
        this.specs = specs;
    }

    @Get
    public List<SpecView> list(Authentication authentication) {
        Principal admin = principals.resolve(authentication);
        return specs.list(admin.org().id()).stream().map(V1SpecsController::toView).toList();
    }

    @Get("/{key}")
    public SpecView get(Authentication authentication, @PathVariable String key) {
        Principal admin = principals.resolve(authentication);
        return toView(specs.findByKey(admin.org().id(), key)
                .orElseThrow(() -> CredrosterException.notFound("spec")));
    }

    /** Creates the spec if the key is new, or replaces the existing one. The source cannot change once set. */
    @Put("/{key}")
    public SpecView put(Authentication authentication, @PathVariable String key, @Body SpecUpsert body) {
        Principal admin = principals.resolve(authentication);
        Set<String> scopes = body.scopes() == null ? Set.of()
                : new LinkedHashSet<>(body.scopes().stream().map(String::trim).filter(s -> !s.isEmpty()).toList());
        boolean allowUnverified = Boolean.TRUE.equals(body.allowUnverified());
        Optional<CredentialSpec> existing = specs.findByKey(admin.org().id(), key);
        if (existing.isPresent()) {
            CredentialSpec current = existing.get();
            if (body.source() != null && !body.source().isBlank() && !body.source().equals(current.source())) {
                throw CredrosterException.conflict("a spec's source cannot be changed (it is " + current.source() + ")");
            }
            return toView(specs.update(admin, current.id(), body.name(), blankToNull(body.description()),
                    blankToNull(body.instructions()), scopes, allowUnverified, body.revokeReplaced()));
        }
        if (body.source() == null || body.source().isBlank()) {
            throw CredrosterException.invalid("source is required to create a spec");
        }
        return toView(specs.create(admin, body.name(), key, body.source(), blankToNull(body.description()),
                blankToNull(body.instructions()), scopes, allowUnverified, null,
                body.revokeReplaced() == null || body.revokeReplaced()));
    }

    /** Idempotent: deleting a spec that is already gone succeeds. A spec still in use answers 409 (from the service). */
    @Delete("/{key}")
    public HttpResponse<?> delete(Authentication authentication, @PathVariable String key) {
        Principal admin = principals.resolve(authentication);
        specs.findByKey(admin.org().id(), key).ifPresent(spec -> specs.delete(admin, spec.id()));
        return HttpResponse.noContent();
    }

    static SpecView toView(CredentialSpec s) {
        return new SpecView(s.id().toString(), s.key(), s.name(), s.source(), s.description(), s.instructions(),
                List.copyOf(s.scopeSet()), s.allowUnverified(), s.revokeReplaced(), s.archivedAt() != null);
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
