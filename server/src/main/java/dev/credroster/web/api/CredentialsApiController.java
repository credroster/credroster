package dev.credroster.web.api;

import dev.credroster.review.AccessReviewService;
import dev.credroster.web.api.ApiDtos.CurrentCredentialDto;
import dev.credroster.web.api.ApiDtos.DependentDto;
import dev.credroster.web.api.ApiDtos.SpecUsageDto;
import dev.credroster.exchange.DependencyService;
import dev.credroster.credential.Credential;
import dev.credroster.credential.CredentialService;
import dev.credroster.credential.CredentialValidator;
import dev.credroster.credential.CredentialState;
import dev.credroster.org.OrganizationUser;
import dev.credroster.org.Principal;
import dev.credroster.secretstore.SecretValue;
import dev.credroster.spec.CredentialSpec;
import dev.credroster.spec.CredentialSpecService;
import dev.credroster.web.api.ApiDtos.CredentialDto;
import dev.credroster.web.api.ApiDtos.RevealedValue;
import dev.credroster.web.api.ApiDtos.SubmitCredentialRequest;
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
import io.micronaut.http.annotation.QueryValue;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.micronaut.security.annotation.Secured;
import io.micronaut.security.authentication.Authentication;
import io.micronaut.security.rules.SecurityRule;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/** A person's credentials, or an identity's when an admin passes {@code as}. */
@Controller("/api/credentials")
@Produces(MediaType.APPLICATION_JSON)
@Secured(SecurityRule.IS_AUTHENTICATED)
@ExecuteOn(TaskExecutors.BLOCKING)
public class CredentialsApiController {

    private final ApiSupport api;
    private final CredentialService credentials;
    private final CredentialSpecService specs;
    private final DependencyService dependencies;
    private final AccessReviewService reviews;

    public CredentialsApiController(ApiSupport api, CredentialService credentials, CredentialSpecService specs,
                                    DependencyService dependencies, AccessReviewService reviews) {
        this.reviews = reviews;
        this.dependencies = dependencies;
        this.api = api;
        this.credentials = credentials;
        this.specs = specs;
    }

    @Get
    public List<CredentialDto> list(HttpRequest<?> request, Authentication authentication,
                                    @QueryValue @Nullable String as) {
        Principal principal = api.principal(request, authentication);
        Map<UUID, CredentialSpec> bySpec = specsById(principal);
        OrganizationUser subject = api.subject(principal, as);
        List<Credential> held = credentials.list(principal, ApiSupport.parse(as));
        Map<UUID, String> flagged = reviews.flagged(principal.org().id(), subject.id(), held);
        java.util.Set<UUID> checking = credentials.checking(held.stream().map(Credential::id).toList());
        return held.stream().map(c -> toDto(c, bySpec, flagged.get(c.id()), checking.contains(c.id()))).toList();
    }

    /**
     * Per spec, the applications reading the caller's (or, with {@code as}, an identity's) credentials through
     * exchange tokens: who stops working if a credential is revoked.
     */
    @Get("/usage")
    public List<SpecUsageDto> usage(HttpRequest<?> request, Authentication authentication,
                                    @QueryValue @Nullable String as) {
        Principal principal = api.principal(request, authentication);
        OrganizationUser subject = api.subject(principal, as);
        return dependencies.usage(principal.org().id(), subject.id()).stream().map(CredentialsApiController::toDto)
                .toList();
    }

    static SpecUsageDto toDto(DependencyService.SpecUsage u) {
        Credential c = u.current();
        return new SpecUsageDto(u.spec().id().toString(), u.spec().name(), u.spec().key(), u.spec().source(),
                c == null ? null : new CurrentCredentialDto(c.id().toString(), c.state().name(), c.sourceAccount(),
                        c.expiry()),
                u.dependents().stream().map(d -> new DependentDto(d.id().toString(), d.kind().name(), d.application(),
                        d.status(), d.expiry(), d.lastReadAt(), d.recentReads())).toList());
    }

    @Get("/{id}")
    public CredentialDto get(HttpRequest<?> request, Authentication authentication, @PathVariable UUID id) {
        Principal principal = api.principal(request, authentication);
        return toDto(credentials.get(principal, id), specsById(principal));
    }

    /** Stores the value and queues validation; the credential starts PENDING. */
    @Post
    public HttpResponse<CredentialDto> submit(HttpRequest<?> request, Authentication authentication,
                                              @Body SubmitCredentialRequest body) {
        Principal principal = api.principal(request, authentication);
        UUID specId = ApiSupport.parse(body.specId());
        if (specId == null) {
            throw dev.credroster.common.CredrosterException.invalid("choose a credential spec");
        }
        Credential created = credentials.submit(principal, ApiSupport.parse(body.as()), specId,
                SecretValue.of(body.value() == null ? "" : body.value()));
        return HttpResponse.created(toDto(created, specsById(principal)));
    }

    @Post("/{id}/reveal")
    public RevealedValue reveal(HttpRequest<?> request, Authentication authentication, @PathVariable UUID id) {
        Principal principal = api.principal(request, authentication);
        return new RevealedValue(credentials.reveal(principal, id).reveal());
    }

    /** The owner agrees to send the value to its source's new address; Credroster checks it again. */
    @Post("/{id}/confirm-destination")
    public CredentialDto confirmDestination(HttpRequest<?> request, Authentication authentication,
                                            @PathVariable UUID id) {
        Principal principal = api.principal(request, authentication);
        return toDto(credentials.confirmDestination(principal, id), specsById(principal));
    }

    /**
     * Checks the credential with its source again now, for example after its scopes were fixed there. The check runs in
     * the background; the credential comes back with {@code checking} set.
     */
    @Post("/{id}/recheck")
    public CredentialDto recheck(HttpRequest<?> request, Authentication authentication, @PathVariable UUID id) {
        Principal principal = api.principal(request, authentication);
        return toDto(credentials.recheck(principal, id), specsById(principal));
    }

    @Post("/{id}/revoke")
    public CredentialDto revoke(HttpRequest<?> request, Authentication authentication, @PathVariable UUID id) {
        Principal principal = api.principal(request, authentication);
        return toDto(credentials.revoke(principal, id), specsById(principal));
    }

    private Map<UUID, CredentialSpec> specsById(Principal principal) {
        return specs.list(principal.org().id()).stream()
                .collect(Collectors.toMap(CredentialSpec::id, Function.identity()));
    }

    CredentialDto toDto(Credential c, Map<UUID, CredentialSpec> specs) {
        return toDto(c, specs, null, credentials.checking(List.of(c.id())).contains(c.id()));
    }

    CredentialDto toDto(Credential c, Map<UUID, CredentialSpec> specs, @Nullable String flaggedIn, boolean checking) {
        CredentialSpec spec = specs.get(c.specId());
        boolean held = spec != null && credentials.destinationHeld(c, spec);
        boolean recheckable = spec != null && !held && !c.state().isTerminal() && c.valueReference() != null;
        return new CredentialDto(c.id().toString(), c.specId().toString(),
                spec == null ? "(deleted spec)" : spec.name(), spec == null ? "" : spec.source(),
                c.state().name(), c.stateReason(), c.verification() == null ? null : c.verification().name(),
                c.sourceAccount(), c.lastValidatedAt(), c.expiry(), c.state() == CredentialState.PENDING,
                c.valueReference() != null,
                c.state() != CredentialState.REVOKED && c.state() != CredentialState.REJECTED, c.createdAt(),
                c.state() == CredentialState.REVOKED && CredentialValidator.REPLACED.equals(c.sourceRevocation()),
                // What revoking it at the source did: REVOKED, REQUESTED, FAILED or UNSUPPORTED. Replaced values say
                // it in their reason instead.
                CredentialValidator.REPLACED.equals(c.sourceRevocation())
                        || CredentialValidator.REVOKED_AT_PROVIDER.equals(c.sourceRevocation()) ? null
                        : c.sourceRevocation(), flaggedIn, held, held ? credentials.hosts(spec) : List.of(),
                checking && !c.state().isTerminal(), recheckable);
    }
}
