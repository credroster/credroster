package dev.credroster.web.api;

import dev.credroster.identity.IdentityService;
import dev.credroster.org.Principal;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.MediaType;
import io.micronaut.http.annotation.Body;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Get;
import io.micronaut.http.annotation.PathVariable;
import io.micronaut.http.annotation.Post;
import io.micronaut.http.annotation.Produces;
import io.micronaut.http.annotation.Put;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.micronaut.security.annotation.Secured;
import io.micronaut.security.authentication.Authentication;
import io.micronaut.security.rules.SecurityRule;
import io.micronaut.serde.annotation.Serdeable;

import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Identities (People and workloads → Identities): the service identities that own credentials, with what can authenticate as them and
 * what looks wrong. Credentials, exchange tokens and who depends on them are read through the same routes as for a person,
 * passing {@code as=<identity id>}; trust policies through {@code /api/admin/workloads}. Deactivating and reactivating
 * use {@code POST /api/admin/users/{id}/status}. There is no delete: an identity is only ever deactivated.
 */
@Controller("/api/admin/identities")
@Produces(MediaType.APPLICATION_JSON)
@Secured(SecurityRule.IS_AUTHENTICATED)
@ExecuteOn(TaskExecutors.BLOCKING)
public class IdentitiesApiController {

    @Serdeable
    public record WarningDto(String code, String message, @Nullable String policyId, @Nullable String specId) {
    }

    /** {@code credentials} counts the specs it holds an active credential for. */
    @Serdeable
    public record IdentityDto(String id, String name, boolean active, Instant createdAt, int credentials,
                              int trustPolicies, int activeTokens, List<WarningDto> warnings) {
    }

    @Serdeable
    public record TrustRequest(@Nullable String name, @Nullable String issuer, @Nullable String audience,
                               @Nullable Map<String, String> claims, @Nullable List<String> specIds,
                               @Nullable Long maxTokenAgeMinutes, boolean enabled) {
    }

    @Serdeable
    public record CreateIdentityRequest(@Nullable String id, @Nullable String name, @Nullable TrustRequest trust) {
    }

    @Serdeable
    public record RenameIdentityRequest(@Nullable String name) {
    }

    private final ApiSupport api;
    private final IdentityService identities;

    public IdentitiesApiController(ApiSupport api, IdentityService identities) {
        this.api = api;
        this.identities = identities;
    }

    @Get
    public List<IdentityDto> list(HttpRequest<?> request, Authentication authentication) {
        return identities.list(api.principal(request, authentication)).stream().map(IdentitiesApiController::toDto)
                .toList();
    }

    @Get("/{id}")
    public IdentityDto get(HttpRequest<?> request, Authentication authentication, @PathVariable UUID id) {
        return toDto(identities.get(api.principal(request, authentication), id));
    }

    /** Creates an identity, and with {@code trust} its first trust policy, in one transaction. */
    @Post
    public HttpResponse<IdentityDto> create(HttpRequest<?> request, Authentication authentication,
                                            @Body CreateIdentityRequest body) {
        Principal admin = api.principal(request, authentication);
        IdentityService.TrustInput trust = null;
        if (body.trust() != null) {
            LinkedHashSet<UUID> specIds = new LinkedHashSet<>();
            if (body.trust().specIds() != null) {
                body.trust().specIds().forEach(s -> specIds.add(ApiSupport.parse(s)));
            }
            trust = new IdentityService.TrustInput(body.trust().name(), body.trust().issuer(), body.trust().audience(),
                    body.trust().claims(), specIds, body.trust().maxTokenAgeMinutes(), body.trust().enabled());
        }
        UUID id = body.id() == null || body.id().isBlank() ? null : ApiSupport.parse(body.id());
        return HttpResponse.created(toDto(identities.create(admin, id, body.name(), trust)));
    }

    @Put("/{id}")
    public IdentityDto rename(HttpRequest<?> request, Authentication authentication, @PathVariable UUID id,
                              @Body RenameIdentityRequest body) {
        return toDto(identities.rename(api.principal(request, authentication), id, body.name()));
    }

    private static IdentityDto toDto(IdentityService.Summary s) {
        return new IdentityDto(s.identity().id().toString(), s.identity().name(), s.identity().isActive(),
                s.identity().createdAt(), s.credentials(), s.trustPolicies(), s.activeTokens(),
                s.warnings().stream().map(w -> new WarningDto(w.code(), w.message(),
                        w.policyId() == null ? null : w.policyId().toString(),
                        w.specId() == null ? null : w.specId().toString())).toList());
    }
}
