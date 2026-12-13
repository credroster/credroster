package dev.credroster.web.api;

import dev.credroster.workload.WorkloadIssuerService;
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
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.micronaut.security.annotation.Secured;
import io.micronaut.security.authentication.Authentication;
import io.micronaut.security.rules.SecurityRule;
import io.micronaut.serde.annotation.Serdeable;

import java.util.List;
import java.util.UUID;

/** The OIDC issuers an organization has configured for workload trust (People and workloads → Issuers). */
@Controller("/api/admin/issuers")
@Produces(MediaType.APPLICATION_JSON)
@Secured(SecurityRule.IS_AUTHENTICATED)
@ExecuteOn(TaskExecutors.BLOCKING)
public class IssuersApiController {

    @Serdeable
    public record IssuerDto(String id, String name, String family, @Nullable String baseUrl, String url,
                            boolean builtIn) {
    }

    @Serdeable
    public record CreateIssuerRequest(@Nullable String name, @Nullable String family, @Nullable String baseUrl) {
    }

    private final ApiSupport api;
    private final WorkloadIssuerService issuers;

    public IssuersApiController(ApiSupport api, WorkloadIssuerService issuers) {
        this.api = api;
        this.issuers = issuers;
    }

    @Get
    public List<IssuerDto> list(HttpRequest<?> request, Authentication authentication) {
        return issuers.list(api.principal(request, authentication)).stream().map(IssuersApiController::toDto).toList();
    }

    @Post
    public HttpResponse<IssuerDto> create(HttpRequest<?> request, Authentication authentication,
                                          @Body CreateIssuerRequest body) {
        return HttpResponse.created(toDto(issuers.create(api.principal(request, authentication), body.name(),
                body.family(), body.baseUrl())));
    }

    @Delete("/{id}")
    public HttpResponse<?> delete(HttpRequest<?> request, Authentication authentication, @PathVariable UUID id) {
        issuers.delete(api.principal(request, authentication), id);
        return HttpResponse.noContent();
    }

    private static IssuerDto toDto(WorkloadIssuerService.Configured c) {
        return new IssuerDto(c.id(), c.name(), c.family(), c.baseUrl(), c.url(), c.builtIn());
    }
}
