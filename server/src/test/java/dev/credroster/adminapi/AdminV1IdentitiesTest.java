package dev.credroster.adminapi;

import dev.credroster.support.ApiTestSupport;
import io.micronaut.context.annotation.Property;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.MediaType;
import io.micronaut.http.MutableHttpRequest;
import io.micronaut.test.extensions.junit5.annotation.MicronautTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The versioned admin API for identities ({@code /api/v1/admin/identities}): keyed by the identity's natural
 * {@code name}. Covers create/read/idempotent PUT, deactivate-on-delete with reactivation, and that the key is required.
 */
@MicronautTest(transactional = false)
@Property(name = "credroster.default-org.admins", value = "v1ident-admin@example.com")
class AdminV1IdentitiesTest extends ApiTestSupport {

    static final String ADMIN = "v1ident-admin@example.com";

    String apiKey;

    @BeforeEach
    void setUp() {
        String expiry = Instant.now().plus(90, ChronoUnit.DAYS).toString();
        apiKey = (String) json(post("/api/admin/settings/api-keys",
                Map.of("name", unique("tf-"), "expiresAt", expiry), ADMIN, null)).get("value");
    }

    private MutableHttpRequest<?> v1(MutableHttpRequest<?> request) {
        return request.accept(MediaType.APPLICATION_JSON).bearerAuth(apiKey);
    }

    @Test
    void putCreatesReadsAndIsIdempotent() {
        String name = unique("ci-");
        Map<String, Object> created = json(v1(HttpRequest.PUT("/api/v1/admin/identities/" + name, Map.of())));
        assertEquals(name, created.get("name"));
        assertEquals(true, created.get("active"));

        assertEquals(name, json(v1(HttpRequest.GET("/api/v1/admin/identities/" + name))).get("name"));
        assertTrue(jsonList(v1(HttpRequest.GET("/api/v1/admin/identities"))).stream()
                .anyMatch(i -> name.equals(i.get("name"))));
        assertEquals(true, json(v1(HttpRequest.PUT("/api/v1/admin/identities/" + name, Map.of()))).get("active"));
    }

    @Test
    void deleteDeactivatesAndPutReactivates() {
        String name = unique("rot-");
        json(v1(HttpRequest.PUT("/api/v1/admin/identities/" + name, Map.of())));
        assertEquals(HttpStatus.NO_CONTENT, status(v1(HttpRequest.DELETE("/api/v1/admin/identities/" + name))));
        assertEquals(false, json(v1(HttpRequest.GET("/api/v1/admin/identities/" + name))).get("active"));
        assertEquals(HttpStatus.NO_CONTENT, status(v1(HttpRequest.DELETE("/api/v1/admin/identities/" + name))));
        assertEquals(true, json(v1(HttpRequest.PUT("/api/v1/admin/identities/" + name, Map.of()))).get("active"));
    }

    @Test
    void missingReadIs404AndTheKeyIsRequired() {
        assertEquals(HttpStatus.NOT_FOUND,
                status(v1(HttpRequest.GET("/api/v1/admin/identities/" + unique("nope-")))));
        assertEquals(HttpStatus.UNAUTHORIZED,
                status(HttpRequest.GET("/api/v1/admin/identities").accept(MediaType.APPLICATION_JSON)));
    }
}
