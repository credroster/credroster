package dev.credroster.web;

import io.micronaut.context.annotation.Value;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.MutableHttpResponse;
import io.micronaut.http.annotation.ResponseFilter;
import io.micronaut.http.annotation.ServerFilter;

/**
 * Adds defense-in-depth security response headers to every response. The app is a same-origin, cookie-session app that
 * renders credential metadata, so these guard against clickjacking, MIME sniffing and injection even though the CSRF
 * guard ({@link dev.credroster.web.api.ApiGuard}) and {@code no-store} on API bodies already hold.
 *
 * <p>The built single-page app loads one hashed module script and one stylesheet from this origin and no inline
 * script, so the Content-Security-Policy forbids inline and third-party script. It is skipped for the API-documentation
 * and dev tooling pages (swagger, redoc, the control panel), which rely on inline scripts; the other headers still apply
 * to them.
 */
@ServerFilter("/**")
public class SecurityHeaders {

    /**
     * No inline or third-party script; styles allow inline because Mantine sets them at runtime; images allow
     * {@code data:} URIs; everything else is same-origin. {@code frame-ancestors 'none'} blocks framing.
     */
    static final String CSP = "default-src 'self'; base-uri 'self'; object-src 'none'; frame-ancestors 'none'; "
            + "script-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' data:; font-src 'self'; "
            + "connect-src 'self'; form-action 'self'";

    private final boolean hsts;

    public SecurityHeaders(@Value("${credroster.public-url:}") String publicUrl) {
        // Only pin https when the deployment is served over it, as the session cookie's Secure flag already is.
        this.hsts = publicUrl.startsWith("https");
    }

    @ResponseFilter
    public void addHeaders(HttpRequest<?> request, MutableHttpResponse<?> response) {
        var headers = response.getHeaders();
        headers.add("X-Content-Type-Options", "nosniff");
        headers.add("Referrer-Policy", "strict-origin-when-cross-origin");
        headers.add("X-Frame-Options", "DENY");
        if (!skipCsp(request.getPath())) {
            headers.add("Content-Security-Policy", CSP);
        }
        if (hsts) {
            headers.add("Strict-Transport-Security", "max-age=31536000; includeSubDomains");
        }
    }

    /** API-documentation and dev tooling pages rely on inline scripts, so the strict {@code script-src} would break them. */
    private static boolean skipCsp(String path) {
        return path.startsWith("/swagger") || path.startsWith("/redoc") || path.startsWith("/control-panel");
    }
}
