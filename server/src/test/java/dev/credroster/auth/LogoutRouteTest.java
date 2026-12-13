package dev.credroster.auth;

import dev.credroster.support.TestAuthenticationFetcher;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.MediaType;
import io.micronaut.http.MutableHttpRequest;
import io.micronaut.http.client.DefaultHttpClientConfiguration;
import io.micronaut.http.client.HttpClient;
import io.micronaut.http.client.exceptions.HttpClientResponseException;
import io.micronaut.runtime.server.EmbeddedServer;
import io.micronaut.test.extensions.junit5.annotation.MicronautTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The logout endpoint is wired to the GET /oauth/logout URL the app's "Log out" links use, not a 404. */
@MicronautTest(transactional = false)
class LogoutRouteTest {

    @Inject
    EmbeddedServer server;

    HttpClient http;

    @BeforeEach
    void client() {
        DefaultHttpClientConfiguration config = new DefaultHttpClientConfiguration();
        config.setFollowRedirects(false);
        http = HttpClient.create(server.getURL(), config);
    }

    @AfterEach
    void close() {
        http.close();
    }

    @Test
    void getOauthLogoutReachesTheLogoutHandlerAndRedirects() {
        HttpResponse<String> response = send(HttpRequest.GET("/oauth/logout")
                .header(TestAuthenticationFetcher.HEADER, "alice@example.com"));
        assertNotEquals(HttpStatus.NOT_FOUND, response.getStatus(),
                "the app links to GET /oauth/logout; it must reach the logout handler, not 404");
        assertTrue(response.getStatus().getCode() >= 300 && response.getStatus().getCode() < 400,
                "logout redirects: " + response.getStatus());
        assertNotNull(response.getHeaders().get("Location"), "logout redirects somewhere");
    }

    private HttpResponse<String> send(MutableHttpRequest<?> request) {
        try {
            return http.toBlocking().exchange(request.accept(MediaType.TEXT_HTML), String.class);
        } catch (HttpClientResponseException e) {
            @SuppressWarnings("unchecked")
            HttpResponse<String> response = (HttpResponse<String>) (HttpResponse<?>) e.getResponse();
            return response;
        }
    }
}
