package dev.credroster.web.api;

import dev.credroster.exchange.ExchangeToken;
import dev.credroster.exchange.ExchangeTokenService;
import dev.credroster.org.Principal;
import dev.credroster.spec.CredentialSpec;
import dev.credroster.spec.CredentialSpecService;
import dev.credroster.web.api.ApiDtos.CreateTokenRequest;
import dev.credroster.web.api.ApiDtos.CreatedToken;
import dev.credroster.web.api.ApiDtos.TokenDto;
import dev.credroster.web.api.ApiDtos.TokensDto;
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

import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Exchange tokens for a person, or for an identity when an admin passes {@code as}. */
@Controller("/api/tokens")
@Produces(MediaType.APPLICATION_JSON)
@Secured(SecurityRule.IS_AUTHENTICATED)
@ExecuteOn(TaskExecutors.BLOCKING)
public class TokensApiController {

    private final ApiSupport api;
    private final ExchangeTokenService tokens;
    private final CredentialSpecService specs;
    private final Clock clock;

    public TokensApiController(ApiSupport api, ExchangeTokenService tokens, CredentialSpecService specs, Clock clock) {
        this.api = api;
        this.tokens = tokens;
        this.specs = specs;
        this.clock = clock;
    }

    @Get
    public TokensDto list(HttpRequest<?> request, Authentication authentication, @QueryValue @Nullable String as) {
        Principal principal = api.principal(request, authentication);
        Map<UUID, CredentialSpec> bySpec = specsById(principal);
        return new TokensDto(tokens.list(principal, ApiSupport.parse(as)).stream().map(t -> toDto(t, bySpec)).toList(),
                principal.org().exchangeTokenMaxExpiry().toHours(),
                principal.org().exchangeTokenDefaultExpiry().toHours());
    }

    /** Creates a token. The response is the only time its value is visible. */
    @Post
    public HttpResponse<CreatedToken> create(HttpRequest<?> request, Authentication authentication,
                                             @Body CreateTokenRequest body) {
        Principal principal = api.principal(request, authentication);
        Set<UUID> specIds = body.specIds() == null ? Set.of()
                : body.specIds().stream().map(ApiSupport::parse).collect(Collectors.toSet());
        ExchangeTokenService.Created created = tokens.create(principal, ApiSupport.parse(body.as()),
                body.application(), specIds, clock.instant().plus(Duration.ofHours(body.hours())));
        return HttpResponse.created(new CreatedToken(toDto(created.token(), specsById(principal)), created.value()));
    }

    @Post("/{id}/revoke")
    public HttpResponse<?> revoke(HttpRequest<?> request, Authentication authentication, @PathVariable UUID id) {
        tokens.revoke(api.principal(request, authentication), id);
        return HttpResponse.noContent();
    }

    private Map<UUID, CredentialSpec> specsById(Principal principal) {
        return specs.list(principal.org().id()).stream()
                .collect(Collectors.toMap(CredentialSpec::id, Function.identity()));
    }

    private TokenDto toDto(ExchangeToken token, Map<UUID, CredentialSpec> bySpec) {
        var names = tokens.specIds(token.id()).stream()
                .map(id -> bySpec.containsKey(id) ? bySpec.get(id).name() : "?").sorted().toList();
        boolean expired = !token.expiry().isAfter(clock.instant());
        String status = token.status().name().equals("REVOKED") ? "REVOKED" : expired ? "EXPIRED" : "ACTIVE";
        return new TokenDto(token.id().toString(), token.application(), names, token.expiry(), status,
                token.lastUsedAt(), status.equals("ACTIVE"));
    }
}
