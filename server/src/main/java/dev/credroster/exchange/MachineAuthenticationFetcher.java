package dev.credroster.exchange;

import dev.credroster.auth.OrganizationResolver;
import dev.credroster.common.CredrosterException;
import dev.credroster.org.Organization;
import dev.credroster.workload.WorkloadIdentityService;
import io.micronaut.http.HttpRequest;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.security.authentication.Authentication;
import io.micronaut.security.filters.AuthenticationFetcher;
import jakarta.inject.Named;
import jakarta.inject.Singleton;
import org.reactivestreams.Publisher;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;

/**
 * Authenticates the machine API through Micronaut Security, never with a user session. Two kinds of bearer token are
 * accepted, told apart by shape (a {@code cst_} value is never tried as a JWT, and a JWT is never looked up as an
 * exchange token):
 *
 * <ul>
 *   <li>an <b>exchange token</b> ({@code cst_...}): looked up, producing a fully-resolved caller;
 *   <li>a person's <b>CLI session</b> ({@code css_...}, from signing in with the browser): looked up the same way;
 *   <li>a workload's own <b>OIDC token</b> (a JWT): <em>verified</em> here (a bad, expired or untrusted token is a 401),
 *       with policy matching deferred to {@link MachineCallers} in the controller so that "valid token, no matching
 *       policy" stays a 403.
 * </ul>
 *
 * <p>Scoped to {@code /api/v1/**} but not {@code /api/v1/admin/**} (the admin API has its own fetcher). The resolved
 * {@link Authentication} carries the {@code MACHINE} role and the ids the controller needs; it never contains a secret
 * value beyond the JWT the caller already presented. DB and crypto run on the blocking pool, off the event loop.
 */
@Singleton
public class MachineAuthenticationFetcher implements AuthenticationFetcher<HttpRequest<?>> {

    public static final String ROLE = "MACHINE";

    private final ExchangeTokenService tokens;
    private final CliSessionService sessions;
    private final WorkloadIdentityService workloads;
    private final OrganizationResolver organizations;
    private final ExecutorService blockingExecutor;

    public MachineAuthenticationFetcher(ExchangeTokenService tokens, CliSessionService sessions,
                                        WorkloadIdentityService workloads,
                                        OrganizationResolver organizations,
                                        @Named(TaskExecutors.BLOCKING) ExecutorService blockingExecutor) {
        this.tokens = tokens;
        this.sessions = sessions;
        this.workloads = workloads;
        this.organizations = organizations;
        this.blockingExecutor = blockingExecutor;
    }

    @Override
    public Publisher<Authentication> fetchAuthentication(HttpRequest<?> request) {
        String path = request.getPath();
        if (!path.startsWith("/api/v1/") || path.startsWith("/api/v1/admin/")) {
            return Mono.empty();
        }
        String presented = bearer(request);
        if (ExchangeTokenService.looksLikeToken(presented)) {
            return Mono.fromCallable(() -> tokens.authenticate(presented).map(MachineAuthenticationFetcher::exchange))
                    .subscribeOn(Schedulers.fromExecutor(blockingExecutor))
                    .flatMap(Mono::justOrEmpty);
        }
        if (CliSessionService.looksLikeSession(presented)) {
            return Mono.fromCallable(() -> sessions.authenticate(presented).map(MachineAuthenticationFetcher::session))
                    .subscribeOn(Schedulers.fromExecutor(blockingExecutor))
                    .flatMap(Mono::justOrEmpty);
        }
        if (looksLikeJwt(presented)) {
            return Mono.fromCallable(() -> workload(request, presented))
                    .subscribeOn(Schedulers.fromExecutor(blockingExecutor))
                    // A bad, expired or untrusted token is simply unauthenticated (401), handled by the security layer.
                    .onErrorResume(CredrosterException.class, e -> Mono.empty());
        }
        return Mono.empty();
    }

    private static Authentication exchange(ExchangeTokenService.Authenticated token) {
        return Authentication.build(token.token().application(), List.of(ROLE), Map.of(
                "kind", "exchange",
                "orgId", token.organization().id().toString(),
                "userId", token.user().id().toString(),
                "specIds", token.specIds().stream().map(UUID::toString).toList(),
                "application", token.token().application(),
                "exchangeTokenId", token.token().id().toString()));
    }

    private static Authentication session(CliSessionService.Authenticated session) {
        return Authentication.build(session.user().email() == null ? "cli" : session.user().email(), List.of(ROLE),
                Map.of(
                        "kind", "session",
                        "orgId", session.organization().id().toString(),
                        "userId", session.user().id().toString(),
                        "client", session.session().client(),
                        "cliSessionId", session.session().id().toString()));
    }

    private Authentication workload(HttpRequest<?> request, String jwt) {
        Organization org = organizations.resolve(request);
        workloads.verify(org, jwt); // throws 401 if the token is not valid and trusted; policy matching is deferred.
        return Authentication.build("workload", List.of(ROLE), Map.of(
                "kind", "workload",
                "orgId", org.id().toString(),
                "token", jwt));
    }

    private static String bearer(HttpRequest<?> request) {
        String header = request.getHeaders().getAuthorization().orElse("");
        return header.regionMatches(true, 0, "Bearer ", 0, 7) ? header.substring(7).trim() : "";
    }

    /** Three dot-separated segments: the shape of a signed JWT. */
    static boolean looksLikeJwt(String token) {
        return token.chars().filter(c -> c == '.').count() == 2 && !token.startsWith(".") && !token.endsWith(".");
    }
}
