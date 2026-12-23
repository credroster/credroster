package dev.credroster.web.api;

import dev.credroster.org.Principal;
import dev.credroster.source.CredentialSource;
import dev.credroster.source.GuideStep;
import dev.credroster.source.SourceConfigService;
import dev.credroster.source.SourceRegistry;
import dev.credroster.spec.CredentialSpec;
import dev.credroster.spec.CredentialSpecService;
import dev.credroster.web.api.ApiDtos.CreateSpecRequest;
import dev.credroster.web.api.ApiDtos.GuideDto;
import dev.credroster.web.api.ApiDtos.GuideStepDto;
import dev.credroster.web.api.ApiDtos.SpecDto;
import dev.credroster.web.api.ApiDtos.UpdateSpecRequest;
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

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;

/** Credential specs: members read them and follow their guides; admins define, edit, archive and delete them. */
@Controller("/api/specs")
@Produces(MediaType.APPLICATION_JSON)
@Secured(SecurityRule.IS_AUTHENTICATED)
@ExecuteOn(TaskExecutors.BLOCKING)
public class SpecsApiController {

    private final ApiSupport api;
    private final CredentialSpecService specs;
    private final SourceRegistry sources;
    private final SourceConfigService sourceConfig;

    public SpecsApiController(ApiSupport api, CredentialSpecService specs, SourceRegistry sources,
                              SourceConfigService sourceConfig) {
        this.api = api;
        this.specs = specs;
        this.sources = sources;
        this.sourceConfig = sourceConfig;
    }

    @Get
    public List<SpecDto> list(HttpRequest<?> request, Authentication authentication) {
        Principal principal = api.principal(request, authentication);
        return specs.list(principal.org().id()).stream().map(SpecsApiController::toDto).toList();
    }

    /** The spec and the source's steps for creating a compliant credential. */
    @Get("/{id}/guide")
    public GuideDto guide(HttpRequest<?> request, Authentication authentication, @PathVariable UUID id) {
        Principal principal = api.principal(request, authentication);
        CredentialSpec spec = specs.get(principal.org().id(), id);
        CredentialSource source = sources.get(spec.source());
        List<GuideStep> steps = source.guide(spec, sourceConfig.get(principal.org().id(), spec.source()));
        return new GuideDto(toDto(spec), withInstructions(spec, steps).stream().map(SpecsApiController::toDto).toList());
    }

    /**
     * The admin's instructions for the spec come first in every guide. Some sources already put them in their own
     * steps (API keys, Cloudflare, Buildkite, OpenBao and Vault, Pocket ID, Atlassian); the others (GitHub, GitLab,
     * Gitea, Forgejo) do not, so add them here.
     */
    static List<GuideStep> withInstructions(CredentialSpec spec, List<GuideStep> steps) {
        String text = spec.instructions();
        if (text == null || text.isBlank()
                || steps.stream().anyMatch(s -> s instanceof GuideStep.Instructions i && text.equals(i.text()))) {
            return steps;
        }
        List<GuideStep> all = new ArrayList<>(steps.size() + 1);
        all.add(new GuideStep.Instructions(text));
        all.addAll(steps);
        return all;
    }

    @Post
    public HttpResponse<SpecDto> create(HttpRequest<?> request, Authentication authentication,
                                        @Body CreateSpecRequest body) {
        Principal principal = api.principal(request, authentication);
        CredentialSpec created = specs.create(principal, body.name(), body.key(), body.source(),
                blankToNull(body.description()),
                blankToNull(body.instructions()), body.scopes() == null ? new LinkedHashSet<>()
                        : new LinkedHashSet<>(body.scopes().stream().map(String::trim).filter(s -> !s.isEmpty())
                        .toList()), body.allowUnverified(), null,
                body.revokeReplaced() == null || body.revokeReplaced());
        return HttpResponse.created(toDto(created));
    }

    @Put("/{id}")
    public SpecDto update(HttpRequest<?> request, Authentication authentication, @PathVariable UUID id,
                          @Body UpdateSpecRequest body) {
        Principal principal = api.principal(request, authentication);
        return toDto(specs.update(principal, id, body.name(), blankToNull(body.description()),
                blankToNull(body.instructions()), scopes(body.scopes()), body.allowUnverified(),
                body.revokeReplaced()));
    }

    @Delete("/{id}")
    public HttpResponse<?> delete(HttpRequest<?> request, Authentication authentication, @PathVariable UUID id) {
        specs.delete(api.principal(request, authentication), id);
        return HttpResponse.noContent();
    }

    /** Hides a spec whose credentials are all revoked, rejected or expired; unlike deleting, its history stays. */
    @Post("/{id}/archive")
    public SpecDto archive(HttpRequest<?> request, Authentication authentication, @PathVariable UUID id) {
        return toDto(specs.archive(api.principal(request, authentication), id));
    }

    @Post("/{id}/unarchive")
    public SpecDto unarchive(HttpRequest<?> request, Authentication authentication, @PathVariable UUID id) {
        return toDto(specs.unarchive(api.principal(request, authentication), id));
    }

    private static LinkedHashSet<String> scopes(List<String> scopes) {
        return scopes == null ? new LinkedHashSet<>()
                : new LinkedHashSet<>(scopes.stream().map(String::trim).filter(s -> !s.isEmpty()).toList());
    }

    static SpecDto toDto(CredentialSpec s) {
        return new SpecDto(s.id().toString(), s.name(), s.key(), s.source(), s.description(), s.instructions(),
                List.copyOf(s.scopeSet()), s.allowUnverified(), s.revokeReplaced(), s.archivedAt());
    }

    private static GuideStepDto toDto(GuideStep step) {
        return switch (step) {
            case GuideStep.Instructions i -> new GuideStepDto("text", i.text(), null);
            case GuideStep.DeepLink d -> new GuideStepDto("link", d.label(), d.url());
            case GuideStep.OAuthRedirect o -> new GuideStepDto("link", "Continue at the source", o.url());
        };
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
