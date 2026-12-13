package dev.credroster.web;

import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.MutableHttpResponse;
import io.micronaut.http.client.HttpClient;
import io.micronaut.http.client.annotation.Client;
import io.micronaut.test.extensions.junit5.annotation.MicronautTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@MicronautTest(transactional = false)
class SecurityHeadersTest {

    @Inject
    @Client("/")
    HttpClient client;

    @Test
    void everyResponseCarriesTheSecurityHeaders() {
        var headers = client.toBlocking().exchange(HttpRequest.GET("/api/session"), String.class).getHeaders();
        assertEquals("nosniff", headers.get("X-Content-Type-Options"));
        assertEquals("DENY", headers.get("X-Frame-Options"));
        assertEquals("strict-origin-when-cross-origin", headers.get("Referrer-Policy"));
        String csp = headers.get("Content-Security-Policy");
        assertNotNull(csp, "a CSP is set");
        assertTrue(csp.contains("frame-ancestors 'none'"), csp);
        assertTrue(csp.contains("script-src 'self';"), "script-src stays strict: " + csp);
        assertNull(headers.get("Strict-Transport-Security"), "no HSTS without an https public-url");
    }

    @Test
    void theStrictCspIsSkippedForApiDocsButOtherHeadersRemain() {
        MutableHttpResponse<?> response = HttpResponse.ok();
        new SecurityHeaders("").addHeaders(HttpRequest.GET("/swagger/credroster.yml"), response);
        assertNull(response.getHeaders().get("Content-Security-Policy"), "doc pages rely on inline scripts");
        assertEquals("nosniff", response.getHeaders().get("X-Content-Type-Options"), "other headers still apply");
    }

    @Test
    void hstsIsAddedWhenThePublicUrlIsHttps() {
        MutableHttpResponse<?> response = HttpResponse.ok();
        new SecurityHeaders("https://credroster.example.com").addHeaders(HttpRequest.GET("/"), response);
        assertTrue(response.getHeaders().get("Strict-Transport-Security").contains("max-age="));
    }
}
