package dev.credroster.support;

import io.micronaut.http.HttpRequest;
import io.micronaut.security.authentication.Authentication;
import io.micronaut.security.filters.AuthenticationFetcher;
import jakarta.inject.Singleton;
import org.reactivestreams.Publisher;
import io.micronaut.core.async.publisher.Publishers;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * Lets tests act as a signed-in user without an identity provider: send {@code X-Test-User: email|role1,role2}.
 * Only exists in the test classpath.
 */
@Singleton
public class TestAuthenticationFetcher implements AuthenticationFetcher<HttpRequest<?>> {

    public static final String HEADER = "X-Test-User";
    public static final String COOKIE = "testuser";

    @Override
    public Publisher<Authentication> fetchAuthentication(HttpRequest<?> request) {
        String header = request.getHeaders().get(HEADER);
        if (header == null) {
            // Browser-driven checks cannot set headers, so a cookie (set by TestLoginController) works too.
            header = request.getCookies().findCookie(COOKIE).map(c -> c.getValue()).orElse(null);
        }
        if (header == null) {
            return Publishers.empty();
        }
        String[] parts = header.split("\\|", 2);
        List<String> roles = parts.length > 1 && !parts[1].isBlank() ? Arrays.asList(parts[1].split(",")) : List.of();
        return Publishers.just(Authentication.build(parts[0], roles,
                Map.of("email", parts[0], "email_verified", true, "name", parts[0])));
    }
}
