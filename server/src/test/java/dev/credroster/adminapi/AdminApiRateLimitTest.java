package dev.credroster.adminapi;

import dev.credroster.support.ApiTestSupport;
import io.micronaut.context.annotation.Property;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.MediaType;
import io.micronaut.test.extensions.junit5.annotation.MicronautTest;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The admin API rate limit: once a key passes its per-minute budget, further calls get 429. */
@MicronautTest(transactional = false)
@Property(name = "credroster.default-org.admins", value = "ratelimit-admin@example.com")
@Property(name = "credroster.admin-api.rate-limit-per-minute", value = "2")
class AdminApiRateLimitTest extends ApiTestSupport {

    static final String ADMIN = "ratelimit-admin@example.com";

    @Test
    @SuppressWarnings("unchecked")
    void capsBurstsFromOneKey() {
        Map<String, Object> created = json(post("/api/admin/settings/api-keys",
                Map.of("name", unique("burst-"), "expiresAt", Instant.now().plus(90, ChronoUnit.DAYS).toString()),
                ADMIN, null));
        String value = (String) created.get("value");

        assertEquals(HttpStatus.OK,
                status(HttpRequest.GET("/api/v1/admin/whoami").accept(MediaType.APPLICATION_JSON).bearerAuth(value)));
        assertEquals(HttpStatus.OK,
                status(HttpRequest.GET("/api/v1/admin/whoami").accept(MediaType.APPLICATION_JSON).bearerAuth(value)));
        assertEquals(HttpStatus.TOO_MANY_REQUESTS,
                status(HttpRequest.GET("/api/v1/admin/whoami").accept(MediaType.APPLICATION_JSON).bearerAuth(value)));
    }
}
