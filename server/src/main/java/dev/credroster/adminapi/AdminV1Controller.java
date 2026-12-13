package dev.credroster.adminapi;

import io.micronaut.http.MediaType;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Get;
import io.micronaut.http.annotation.Produces;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.micronaut.openapi.annotation.OpenAPIGroup;
import io.micronaut.security.annotation.Secured;
import io.micronaut.security.authentication.Authentication;
import io.swagger.v3.oas.annotations.tags.Tag;

import java.util.Map;

/**
 * The versioned admin API ({@code /api/v1/admin}) — the stable contract automation (Terraform) calls with an admin API
 * key. Authenticated by {@link AdminApiKeyAuthenticationFetcher} through Micronaut Security and guarded by
 * {@code @Secured(AdminApiKeyService.ROLE)}, so only a request carrying a valid key reaches it; the injected
 * {@link Authentication} carries the organization and service actor the key acts as.
 *
 * <p>For now it exposes only {@code whoami}, which proves a key authenticates. The resource endpoints (sources, specs,
 * identities, issuers, workload trust) are the next phase.
 */
@Tag(name = "Admin API (v1)")
@OpenAPIGroup("admin-v1")
@Controller("/api/v1/admin")
@Secured(AdminApiKeyService.ROLE)
@ExecuteOn(TaskExecutors.BLOCKING)
@Produces(MediaType.APPLICATION_JSON)
public class AdminV1Controller {

    @Get("/whoami")
    public Map<String, Object> whoami(Authentication authentication) {
        Map<String, Object> attributes = authentication.getAttributes();
        return Map.of(
                "organization", attributes.get("orgCode"),
                "organizationId", attributes.get("orgId"),
                "actor", authentication.getName(),
                "keyId", attributes.get("keyId"),
                "admin", true);
    }
}
