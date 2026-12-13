package dev.credroster.web;

import dev.credroster.support.TestAuthenticationFetcher;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.MediaType;
import io.micronaut.http.MutableHttpRequest;
import io.micronaut.http.client.HttpClient;
import io.micronaut.http.client.annotation.Client;
import io.micronaut.http.client.exceptions.HttpClientResponseException;
import io.micronaut.test.extensions.junit5.annotation.MicronautTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The metrics endpoints (/prometheus scrape and /metrics browse) must not be reachable anonymously — micronaut
 * -micrometer ships them non-sensitive, so the production profile requires authentication for them. Health stays
 * anonymous for liveness/readiness probes but exposes no component details to anonymous callers.
 */
@MicronautTest(transactional = false)
class MetricsEndpointSecurityTest {

    @Inject
    @Client("/")
    HttpClient http;

    @Test
    void prometheusIsNotReachableAnonymously() {
        assertEquals(401, get(HttpRequest.GET("/prometheus").accept(MediaType.TEXT_PLAIN)).code(),
                "anonymous callers must not be able to scrape /prometheus");
    }

    @Test
    void metricsBrowseIsNotReachableAnonymously() {
        assertEquals(401, get(HttpRequest.GET("/metrics")).code(),
                "anonymous callers must not be able to read /metrics");
    }

    @Test
    void prometheusIsReadableWhenAuthenticated() {
        HttpResponse<String> response = get(HttpRequest.GET("/prometheus").accept(MediaType.TEXT_PLAIN)
                .header(TestAuthenticationFetcher.HEADER, "ops@example.com"));
        assertEquals(200, response.code(), "a credentialed scraper can read /prometheus");
        assertTrue(response.body() != null && response.body().contains("jvm_"), "the scrape output carries metrics");
    }

    @Test
    void healthIsAnonymousButHidesDetails() {
        HttpResponse<String> response = get(HttpRequest.GET("/health"));
        assertEquals(200, response.code(), "liveness/readiness probes read /health without signing in");
        assertTrue(response.body() != null && response.body().contains("\"status\":\"UP\""), "health reports a status");
        assertEquals("{\"status\":\"UP\"}", response.body(), "only the status, with no empty fields");
        assertFalse(response.body().contains("\"details\":{"),
                "health must not expose component details to anonymous callers");
    }

    @Test
    void signedInCallersSeeHealthDetails() {
        HttpResponse<String> response = get(HttpRequest.GET("/health")
                .header(TestAuthenticationFetcher.HEADER, "ops@example.com"));
        assertEquals(200, response.code());
        assertTrue(response.body().contains("\"name\":\"credroster\""), response.body());
        assertTrue(response.body().contains("\"details\":{"), response.body());
        assertTrue(response.body().contains("\"jdbc\""), "component details are written out: " + response.body());
    }

    private HttpResponse<String> get(MutableHttpRequest<?> request) {
        try {
            return http.toBlocking().exchange(request, String.class);
        } catch (HttpClientResponseException e) {
            @SuppressWarnings("unchecked")
            HttpResponse<String> response = (HttpResponse<String>) (HttpResponse<?>) e.getResponse();
            return response;
        }
    }
}
