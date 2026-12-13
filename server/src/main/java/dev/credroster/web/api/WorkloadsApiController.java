package dev.credroster.web.api;

import dev.credroster.org.Principal;
import dev.credroster.workload.WorkloadIdentityService;
import dev.credroster.workload.WorkloadTrust;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.MediaType;
import io.micronaut.http.annotation.Body;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Delete;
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

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Trust policies for workload identity (People and workloads → Identities, on an identity's Trust policies tab). */
@Controller("/api/admin/workloads")
@Produces(MediaType.APPLICATION_JSON)
@Secured(SecurityRule.IS_AUTHENTICATED)
@ExecuteOn(TaskExecutors.BLOCKING)
public class WorkloadsApiController {

    @Serdeable
    public record TrustPolicyDto(String id, String name, String issuer, String audience, Map<String, String> claims,
                                 String userId, List<String> specIds, @Nullable Long maxTokenAgeMinutes, boolean enabled,
                                 List<String> overlaps) {
    }

    @Serdeable
    public record SaveTrustPolicyRequest(@Nullable String name, @Nullable String issuer, @Nullable String audience,
                                         @Nullable Map<String, String> claims, @Nullable String userId,
                                         @Nullable List<String> specIds, @Nullable Long maxTokenAgeMinutes,
                                         boolean enabled) {
    }

    private final ApiSupport api;
    private final WorkloadIdentityService workloads;

    public WorkloadsApiController(ApiSupport api, WorkloadIdentityService workloads) {
        this.api = api;
        this.workloads = workloads;
    }

    @Get
    public List<TrustPolicyDto> list(HttpRequest<?> request, Authentication authentication) {
        List<WorkloadTrust> all = workloads.list(api.principal(request, authentication));
        Map<UUID, List<String>> overlaps = workloads.overlaps(all);
        return all.stream().map(p -> toDto(p, overlaps.getOrDefault(p.id(), List.of()))).toList();
    }

    @Post
    public HttpResponse<TrustPolicyDto> create(HttpRequest<?> request, Authentication authentication,
                                               @Body SaveTrustPolicyRequest body) {
        WorkloadTrust saved = workloads.save(api.principal(request, authentication), null, input(body));
        return HttpResponse.created(toDto(saved, workloads.overlapWarnings(saved)));
    }

    @Put("/{id}")
    public TrustPolicyDto update(HttpRequest<?> request, Authentication authentication, @PathVariable UUID id,
                                 @Body SaveTrustPolicyRequest body) {
        WorkloadTrust saved = workloads.save(api.principal(request, authentication), id, input(body));
        return toDto(saved, workloads.overlapWarnings(saved));
    }

    @Delete("/{id}")
    public HttpResponse<?> delete(HttpRequest<?> request, Authentication authentication, @PathVariable UUID id) {
        Principal admin = api.principal(request, authentication);
        workloads.delete(admin, id);
        return HttpResponse.noContent();
    }

    private static WorkloadIdentityService.Input input(SaveTrustPolicyRequest body) {
        LinkedHashSet<UUID> specIds = new LinkedHashSet<>();
        if (body.specIds() != null) {
            body.specIds().forEach(s -> specIds.add(ApiSupport.parse(s)));
        }
        return new WorkloadIdentityService.Input(body.name(), body.issuer(), body.audience(), body.claims(),
                ApiSupport.parse(body.userId()), specIds, body.maxTokenAgeMinutes(), body.enabled());
    }

    private TrustPolicyDto toDto(WorkloadTrust p, List<String> overlaps) {
        return new TrustPolicyDto(p.id().toString(), p.name(), p.issuer(), p.audience(), workloads.claimMap(p),
                p.userId().toString(), p.specIdSet().stream().map(UUID::toString).toList(),
                p.maxTokenAge().map(java.time.Duration::toMinutes).orElse(null), p.enabled(), overlaps);
    }
}
