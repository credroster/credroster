package dev.credroster.adminapi;

import dev.credroster.common.CredrosterException;
import dev.credroster.identity.IdentityService;
import dev.credroster.org.OrganizationService;
import dev.credroster.org.Principal;
import dev.credroster.org.UserStatus;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.MediaType;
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

import java.util.List;
import java.util.Optional;

/**
 * Identities over the versioned admin API, keyed by their natural {@code name} so Terraform can manage them
 * declaratively. A thin facade over {@link IdentityService} — the same service the browser API's
 * {@code IdentitiesApiController} uses. Identities are never hard-deleted: {@code DELETE} deactivates, and {@code PUT}
 * reactivates a previously-deactivated name, matching "destroying an identity deactivates it".
 */
@Tag(name = "Admin API (v1)")
@OpenAPIGroup("admin-v1")
@Controller("/api/v1/admin/identities")
@Secured(AdminApiKeyService.ROLE)
@ExecuteOn(TaskExecutors.BLOCKING)
@Produces(MediaType.APPLICATION_JSON)
public class V1IdentitiesController {

    /** An identity as the versioned API returns it: its id, natural-key name, and whether it is active. */
    @Serdeable
    public record IdentityView(String id, String name, boolean active) {
    }

    private final AdminApiPrincipals principals;
    private final IdentityService identities;
    private final OrganizationService organizations;

    public V1IdentitiesController(AdminApiPrincipals principals, IdentityService identities,
                                  OrganizationService organizations) {
        this.principals = principals;
        this.identities = identities;
        this.organizations = organizations;
    }

    @Get
    public List<IdentityView> list(Authentication authentication) {
        Principal admin = principals.resolve(authentication);
        return identities.list(admin).stream().map(V1IdentitiesController::toView).toList();
    }

    @Get("/{name}")
    public IdentityView get(Authentication authentication, @PathVariable String name) {
        Principal admin = principals.resolve(authentication);
        return toView(find(admin, name).orElseThrow(() -> CredrosterException.notFound("identity")));
    }

    /** Creates the identity if the name is new, reactivates it if it was deactivated, or is a no-op if already active. */
    @Put("/{name}")
    public IdentityView put(Authentication authentication, @PathVariable String name) {
        Principal admin = principals.resolve(authentication);
        Optional<IdentityService.Summary> existing = find(admin, name);
        if (existing.isPresent()) {
            IdentityService.Summary summary = existing.get();
            if (!summary.identity().isActive()) {
                organizations.setStatus(admin, summary.identity().id(), UserStatus.ACTIVE);
                return toView(identities.get(admin, summary.identity().id()));
            }
            return toView(summary);
        }
        return toView(identities.create(admin, null, name, null));
    }

    /** Idempotent: destroying an identity only deactivates it; an already-gone or already-inactive name is a no-op. */
    @Delete("/{name}")
    public HttpResponse<?> delete(Authentication authentication, @PathVariable String name) {
        Principal admin = principals.resolve(authentication);
        find(admin, name).filter(summary -> summary.identity().isActive())
                .ifPresent(summary -> organizations.setStatus(admin, summary.identity().id(), UserStatus.DEACTIVATED));
        return HttpResponse.noContent();
    }

    private Optional<IdentityService.Summary> find(Principal admin, String name) {
        return identities.list(admin).stream()
                .filter(summary -> summary.identity().name().equalsIgnoreCase(name)).findFirst();
    }

    static IdentityView toView(IdentityService.Summary summary) {
        return new IdentityView(summary.identity().id().toString(), summary.identity().name(),
                summary.identity().isActive());
    }
}
