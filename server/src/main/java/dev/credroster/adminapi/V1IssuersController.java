package dev.credroster.adminapi;

import dev.credroster.common.CredrosterException;
import dev.credroster.org.Principal;
import dev.credroster.workload.WorkloadIssuerService;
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

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Configured OIDC issuers over the versioned admin API, keyed by their natural {@code name}. A thin facade over
 * {@link WorkloadIssuerService} — the same service the browser API's {@code IssuersApiController} uses. An issuer's
 * {@code family} and {@code address} are immutable once set (the service has no update): a changed value answers 409,
 * so Terraform recreates. The built-in GitHub/GitLab issuers are read-only — they can be read but not changed or
 * deleted.
 */
@Tag(name = "Admin API (v1)")
@OpenAPIGroup("admin-v1")
@Controller("/api/v1/admin/issuers")
@Secured(AdminApiKeyService.ROLE)
@ExecuteOn(TaskExecutors.BLOCKING)
@Produces(MediaType.APPLICATION_JSON)
public class V1IssuersController {

    /** An issuer as the versioned API returns it. {@code url} is derived from family + address and exported. */
    @Serdeable
    public record IssuerView(String id, String name, String family, @Nullable String address, String url,
                             boolean builtIn) {
    }

    /** The desired state of an issuer sent to {@code PUT /issuers/{name}}: its family and (for some families) address. */
    @Serdeable
    public record IssuerUpsert(@Nullable String family, @Nullable String address) {
    }

    private final AdminApiPrincipals principals;
    private final WorkloadIssuerService issuers;

    public V1IssuersController(AdminApiPrincipals principals, WorkloadIssuerService issuers) {
        this.principals = principals;
        this.issuers = issuers;
    }

    @Get
    public List<IssuerView> list(Authentication authentication) {
        Principal admin = principals.resolve(authentication);
        return issuers.list(admin).stream().map(V1IssuersController::toView).toList();
    }

    @Get("/{name}")
    public IssuerView get(Authentication authentication, @PathVariable String name) {
        Principal admin = principals.resolve(authentication);
        return toView(find(admin, name).orElseThrow(() -> CredrosterException.notFound("issuer")));
    }

    /** Creates the issuer if the name is new; family and address are immutable, so changing them answers 409. */
    @Put("/{name}")
    public IssuerView put(Authentication authentication, @PathVariable String name, @Body IssuerUpsert body) {
        Principal admin = principals.resolve(authentication);
        Optional<WorkloadIssuerService.Configured> existing = find(admin, name);
        if (existing.isPresent()) {
            WorkloadIssuerService.Configured current = existing.get();
            if (current.builtIn()) {
                throw CredrosterException.conflict("the built-in issuer " + name + " is read-only");
            }
            boolean familyChanged = body.family() != null && !body.family().isBlank()
                    && !body.family().equals(current.family());
            boolean addressChanged = body.address() != null
                    && !body.address().trim().equals(current.baseUrl() == null ? "" : current.baseUrl());
            if (familyChanged || addressChanged) {
                throw CredrosterException.conflict("an issuer's family and address cannot be changed; delete and "
                        + "recreate it to change them");
            }
            return toView(current);
        }
        if (body.family() == null || body.family().isBlank()) {
            throw CredrosterException.invalid("family is required to create an issuer");
        }
        return toView(issuers.create(admin, name, body.family(), blankToNull(body.address())));
    }

    /** Idempotent: an already-gone issuer is a no-op. A built-in issuer cannot be deleted (409). */
    @Delete("/{name}")
    public HttpResponse<?> delete(Authentication authentication, @PathVariable String name) {
        Principal admin = principals.resolve(authentication);
        Optional<WorkloadIssuerService.Configured> existing = find(admin, name);
        if (existing.isPresent()) {
            WorkloadIssuerService.Configured current = existing.get();
            if (current.builtIn()) {
                throw CredrosterException.conflict("the built-in issuer " + name + " cannot be deleted");
            }
            issuers.delete(admin, UUID.fromString(current.id()));
        }
        return HttpResponse.noContent();
    }

    private Optional<WorkloadIssuerService.Configured> find(Principal admin, String name) {
        return issuers.list(admin).stream().filter(c -> c.name().equalsIgnoreCase(name)).findFirst();
    }

    static IssuerView toView(WorkloadIssuerService.Configured c) {
        return new IssuerView(c.id(), c.name(), c.family(), c.baseUrl(), c.url(), c.builtIn());
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
