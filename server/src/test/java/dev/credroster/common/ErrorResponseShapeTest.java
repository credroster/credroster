package dev.credroster.common;

import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.client.HttpClient;
import io.micronaut.http.client.annotation.Client;
import io.micronaut.http.client.exceptions.HttpClientResponseException;
import io.micronaut.test.extensions.junit5.annotation.MicronautTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Errors Micronaut raises itself carry only a message, like the app's own errors (issue #96). */
@MicronautTest(transactional = false)
class ErrorResponseShapeTest {

    @Inject @Client("/") HttpClient http;

    @SuppressWarnings("unchecked")
    private Map<String, Object> errorBody(HttpRequest<?> request, HttpStatus expected) {
        HttpClientResponseException e = assertThrows(HttpClientResponseException.class,
                () -> http.toBlocking().exchange(request, Map.class));
        assertEquals(expected, e.getStatus());
        return e.getResponse().getBody(Map.class).orElseThrow();
    }

    @Test
    void unauthorizedIsJustAMessage() {
        Map<String, Object> body = errorBody(HttpRequest.GET("/api/v1/credentials/anything")
                .bearerAuth("not-a-real-token"), HttpStatus.UNAUTHORIZED);
        assertEquals(Set.of("message"), body.keySet());
        assertEquals("Unauthorized", body.get("message"));
    }

    @Test
    void unauthorizedWithoutATokenIsJustAMessage() {
        Map<String, Object> body = errorBody(HttpRequest.GET("/api/v1/credentials"), HttpStatus.UNAUTHORIZED);
        assertEquals(Set.of("message"), body.keySet());
    }
}
