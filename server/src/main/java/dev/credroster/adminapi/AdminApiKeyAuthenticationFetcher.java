package dev.credroster.adminapi;

import dev.credroster.org.Principal;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.http.HttpRequest;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.security.authentication.Authentication;
import io.micronaut.security.filters.AuthenticationFetcher;
import jakarta.inject.Named;
import jakarta.inject.Singleton;
import org.reactivestreams.Publisher;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.util.Map;
import java.util.concurrent.ExecutorService;

/**
 * Authenticates admin API keys for the versioned admin API through Micronaut Security, the framework's own hook for
 * custom credentials (the same one the test harness uses for {@code X-Test-User}). It reads
 * {@code Authorization: Bearer cat_...}, looks the key up, and returns an {@link Authentication} carrying the
 * {@link AdminApiKeyService#ROLE} role and the organization and service actor the key acts as. {@code @Secured} on the
 * controllers then enforces access and Micronaut renders the rejection, so no hand-rolled filter authenticates here.
 *
 * <p>Scoped to {@code /api/v1/admin/**} and to {@code cat_} values, so it never touches the browser session or the
 * workload-token paths. The key's value is never logged.
 */
@Singleton
public class AdminApiKeyAuthenticationFetcher implements AuthenticationFetcher<HttpRequest<?>> {

    private final AdminApiKeyService keys;
    private final ExecutorService blockingExecutor;

    public AdminApiKeyAuthenticationFetcher(AdminApiKeyService keys,
                                            @Named(TaskExecutors.BLOCKING) ExecutorService blockingExecutor) {
        this.keys = keys;
        this.blockingExecutor = blockingExecutor;
    }

    @Override
    public Publisher<Authentication> fetchAuthentication(HttpRequest<?> request) {
        if (!request.getPath().startsWith("/api/v1/admin/")) {
            return Mono.empty();
        }
        String presented = bearer(request);
        if (!AdminApiKeyService.looksLikeKey(presented)) {
            return Mono.empty();
        }
        // The lookup hits the database (and records last-used), so run it on the blocking pool, not the event loop.
        return Mono.fromCallable(() -> keys.authenticate(presented))
                .subscribeOn(Schedulers.fromExecutor(blockingExecutor))
                .flatMap(result -> result.map(a -> Mono.just(authentication(a))).orElseGet(Mono::empty));
    }

    private static Authentication authentication(AdminApiKeyService.Authenticated authenticated) {
        Principal principal = authenticated.principal();
        return Authentication.build(principal.user().name(), AdminApiKeyService.roles(authenticated.key().scope()),
                Map.of("orgId", principal.org().id().toString(),
                        "orgCode", principal.org().code(),
                        "actorId", principal.user().id().toString(),
                        "keyId", authenticated.key().id().toString()));
    }

    @Nullable
    private static String bearer(HttpRequest<?> request) {
        String header = request.getHeaders().getAuthorization().orElse("");
        return header.regionMatches(true, 0, "Bearer ", 0, 7) ? header.substring(7).trim() : "";
    }
}
