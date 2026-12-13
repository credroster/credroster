package dev.credroster.adminapi;

import dev.credroster.common.CredrosterException;
import dev.credroster.identity.IdentityService;
import dev.credroster.org.OrganizationService;
import dev.credroster.org.Principal;
import dev.credroster.spec.CredentialSpecService;
import dev.credroster.workload.WorkloadIdentityService;
import dev.credroster.workload.WorkloadTrust;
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

import java.time.Duration;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Workload-trust policies over the versioned admin API, keyed by their natural {@code name}. A thin facade over
 * {@link WorkloadIdentityService} — the same service the browser API's {@code WorkloadsApiController} uses. The policy
 * references its identity by {@code name} and its specs by {@code key} (natural keys), which this controller resolves
 * to ids; the {@code issuer} is a literal URL (the provider resolves a {@code credroster_issuer} reference to its
 * {@code url} before calling). All validation — issuer shape, a required audience, at least one specific claim — comes
 * from the service unchanged.
 */
@Tag(name = "Admin API (v1)")
@OpenAPIGroup("admin-v1")
@Controller("/api/v1/admin/workload-trust")
@Secured(AdminApiKeyService.ROLE)
@ExecuteOn(TaskExecutors.BLOCKING)
@Produces(MediaType.APPLICATION_JSON)
public class V1WorkloadTrustController {

    /** A trust policy as the versioned API returns it: identity by name and specs by key, not by id. */
    @Serdeable
    public record TrustView(String id, String name, String issuer, String audience, Map<String, String> claims,
                            String identity, List<String> specs, @Nullable Long maxTokenAgeMinutes, boolean enabled) {
    }

    /** The desired state of a trust policy sent to {@code PUT /workload-trust/{name}}. */
    @Serdeable
    public record TrustUpsert(@Nullable String issuer, @Nullable String audience, @Nullable Map<String, String> claims,
                              @Nullable String identity, @Nullable List<String> specs,
                              @Nullable Long maxTokenAgeMinutes, boolean enabled) {
    }

    private final AdminApiPrincipals principals;
    private final WorkloadIdentityService workloads;
    private final IdentityService identities;
    private final CredentialSpecService specs;
    private final OrganizationService organizations;

    public V1WorkloadTrustController(AdminApiPrincipals principals, WorkloadIdentityService workloads,
                                     IdentityService identities, CredentialSpecService specs,
                                     OrganizationService organizations) {
        this.principals = principals;
        this.workloads = workloads;
        this.identities = identities;
        this.specs = specs;
        this.organizations = organizations;
    }

    @Get
    public List<TrustView> list(Authentication authentication) {
        Principal admin = principals.resolve(authentication);
        return workloads.list(admin).stream().map(p -> toView(admin, p)).toList();
    }

    @Get("/{name}")
    public TrustView get(Authentication authentication, @PathVariable String name) {
        Principal admin = principals.resolve(authentication);
        return toView(admin, find(admin, name).orElseThrow(() -> CredrosterException.notFound("trust policy")));
    }

    /** Creates the policy if the name is new, or replaces it. Identity and specs are given by natural key. */
    @Put("/{name}")
    public TrustView put(Authentication authentication, @PathVariable String name, @Body TrustUpsert body) {
        Principal admin = principals.resolve(authentication);
        UUID userId = resolveIdentity(admin, body.identity());
        LinkedHashSet<UUID> specIds = resolveSpecs(admin, body.specs());
        WorkloadIdentityService.Input input = new WorkloadIdentityService.Input(name, body.issuer(), body.audience(),
                body.claims(), userId, specIds, body.maxTokenAgeMinutes(), body.enabled());
        UUID id = find(admin, name).map(WorkloadTrust::id).orElse(null);
        return toView(admin, workloads.save(admin, id, input));
    }

    /** Idempotent: an already-gone policy is a no-op. */
    @Delete("/{name}")
    public HttpResponse<?> delete(Authentication authentication, @PathVariable String name) {
        Principal admin = principals.resolve(authentication);
        find(admin, name).ifPresent(policy -> workloads.delete(admin, policy.id()));
        return HttpResponse.noContent();
    }

    private Optional<WorkloadTrust> find(Principal admin, String name) {
        return workloads.list(admin).stream().filter(p -> p.name().equalsIgnoreCase(name)).findFirst();
    }

    private UUID resolveIdentity(Principal admin, @Nullable String name) {
        if (name == null || name.isBlank()) {
            throw CredrosterException.invalid("identity is required (the name of the identity the workload acts as)");
        }
        return identities.list(admin).stream().filter(s -> s.identity().name().equalsIgnoreCase(name))
                .map(s -> s.identity().id()).findFirst()
                .orElseThrow(() -> CredrosterException.invalid("unknown identity: " + name));
    }

    private LinkedHashSet<UUID> resolveSpecs(Principal admin, @Nullable List<String> keys) {
        LinkedHashSet<UUID> ids = new LinkedHashSet<>();
        if (keys != null) {
            for (String key : keys) {
                ids.add(specs.findByKey(admin.org().id(), key)
                        .orElseThrow(() -> CredrosterException.invalid("unknown spec: " + key)).id());
            }
        }
        return ids;
    }

    private TrustView toView(Principal admin, WorkloadTrust policy) {
        String identity = organizations.user(admin.org().id(), policy.userId()).name();
        List<String> specKeys = policy.specIdSet().stream()
                .map(id -> specs.get(admin.org().id(), id).key()).sorted().toList();
        return new TrustView(policy.id().toString(), policy.name(), policy.issuer(), policy.audience(),
                workloads.claimMap(policy), identity, specKeys,
                policy.maxTokenAge().map(Duration::toMinutes).orElse(null), policy.enabled());
    }
}
