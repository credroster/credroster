package dev.credroster.web.api;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.http.HttpMethod;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.MutableHttpResponse;
import io.micronaut.http.annotation.RequestFilter;
import io.micronaut.http.annotation.ResponseFilter;
import io.micronaut.http.annotation.ServerFilter;

import java.net.URI;
import java.util.Map;

/**
 * Protects the browser API. State-changing calls must carry {@code X-Requested-With}, which a page on another site
 * cannot add without a CORS preflight that this server never allows, and must come from the same origin. Every
 * response is {@code no-store} because bodies can contain secrets.
 */
@ServerFilter("/api/**")
public class ApiGuard {

    public static final String HEADER = "X-Requested-With";

    @RequestFilter
    @Nullable
    public HttpResponse<?> check(HttpRequest<?> request) {
        // The machine API (/api/v1) is called by applications with a bearer token, not by browsers.
        if (request.getPath().startsWith("/api/v1/")) {
            return null;
        }
        if (request.getMethod() == HttpMethod.GET || request.getMethod() == HttpMethod.HEAD) {
            return null;
        }
        boolean sameOrigin = isSameOrigin(request.getHeaders().get("Origin"),
                request.getHeaders().get("Host"), request.getHeaders().get("Sec-Fetch-Site"));
        if (!sameOrigin || request.getHeaders().get(HEADER) == null) {
            return HttpResponse.status(HttpStatus.FORBIDDEN).body(Map.of("message", "cross-site request refused"));
        }
        return null;
    }

    @ResponseFilter
    public void noStore(MutableHttpResponse<?> response) {
        response.getHeaders().add("Cache-Control", "no-store");
    }

    /**
     * Browsers send Origin (and Sec-Fetch-Site) on state-changing requests, so a request from another site is
     * refused. Requests with neither header are not browser requests and are allowed.
     */
    public static boolean isSameOrigin(@Nullable String origin, @Nullable String host, @Nullable String fetchSite) {
        if (fetchSite != null && !fetchSite.equals("same-origin") && !fetchSite.equals("none")) {
            return false;
        }
        if (origin == null || origin.equals("null")) {
            return origin == null;
        }
        try {
            String authority = URI.create(origin).getAuthority();
            return authority != null && authority.equalsIgnoreCase(host);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }
}
