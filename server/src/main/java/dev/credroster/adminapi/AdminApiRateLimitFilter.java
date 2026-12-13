package dev.credroster.adminapi;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.core.order.Ordered;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.annotation.RequestFilter;
import io.micronaut.http.annotation.ServerFilter;
import io.micronaut.http.filter.ServerFilterPhase;
import io.micronaut.security.authentication.Authentication;

import java.security.Principal;
import java.util.Map;
import java.util.UUID;

/**
 * Rate limits the versioned admin API per key. Rate limiting is not something Micronaut provides, so it stays a small
 * filter — but it runs <em>after</em> Micronaut Security has authenticated (see {@link #getOrder()}), reading the key
 * id from the resolved {@link Authentication} rather than re-doing any authentication itself.
 */
@ServerFilter("/api/v1/admin/**")
public class AdminApiRateLimitFilter implements Ordered {

    private final AdminApiRateLimiter rateLimiter;

    public AdminApiRateLimitFilter(AdminApiRateLimiter rateLimiter) {
        this.rateLimiter = rateLimiter;
    }

    @RequestFilter
    @Nullable
    public HttpResponse<?> limit(HttpRequest<?> request) {
        Principal principal = request.getUserPrincipal().orElse(null);
        if (!(principal instanceof Authentication authentication)) {
            return null; // Unauthenticated requests are rejected by Micronaut Security, not here.
        }
        Object keyId = authentication.getAttributes().get("keyId");
        if (keyId == null) {
            return null;
        }
        if (!rateLimiter.tryAcquire(UUID.fromString(keyId.toString()))) {
            return HttpResponse.status(HttpStatus.TOO_MANY_REQUESTS)
                    .header("Retry-After", "60")
                    .body(Map.of("message", "rate limit exceeded"));
        }
        return null;
    }

    @Override
    public int getOrder() {
        // After the security filter, so the key's Authentication is already resolved on the request.
        return ServerFilterPhase.SECURITY.after();
    }
}
