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
 * The versioned admin API for issuers ({@code /api/v1/admin/issuers}): keyed by the issuer's natural {@code name}.
 * Covers PUT create, read by name, the family/address-immutable 409, idempotent delete, and that the built-in
 * GitHub/GitLab issuers are read-only.
 */
@MicronautTest(transactional = false)
@Property(name = "credroster.default-org.admins", value = "v1issuer-admin@example.com")
class AdminV1IssuersTest extends ApiTestSupport {

    static final String ADMIN = "v1issuer-admin@example.com";
    static final String GITHUB_BUILTIN = "/api/v1/admin/issuers/GitHub%20Actions";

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

    private Map<String, Object> putIssuer(String name) {
        return json(v1(HttpRequest.PUT("/api/v1/admin/issuers/" + name,
                Map.of("family", "gitea", "address", "https://gitea.example.com"))));
    }

    @Test
    void putCreatesReadsAndListsBuiltIns() {
        String name = unique("gitea-");
        Map<String, Object> created = putIssuer(name);
        assertEquals(name, created.get("name"));
        assertEquals("gitea", created.get("family"));
        assertEquals(false, created.get("builtIn"));
        assertTrue(((String) created.get("url")).startsWith("https://gitea.example.com"));

        assertEquals("gitea", json(v1(HttpRequest.GET("/api/v1/admin/issuers/" + name))).get("family"));
        assertTrue(jsonList(v1(HttpRequest.GET("/api/v1/admin/issuers"))).stream()
                .anyMatch(i -> "GitHub Actions".equals(i.get("name")) && Boolean.TRUE.equals(i.get("builtIn"))));
        // Idempotent: the same desired state is a no-op.
        assertEquals(name, putIssuer(name).get("name"));
    }

    @Test
    void familyAndAddressAreImmutable() {
        String name = unique("imm-");
        putIssuer(name);
        assertEquals(HttpStatus.CONFLICT, status(v1(HttpRequest.PUT("/api/v1/admin/issuers/" + name,
                Map.of("family", "forgejo", "address", "https://forgejo.example.com")))));
    }

    @Test
    void builtInsAreReadOnlyAndDeleteIsIdempotent() {
        assertEquals(HttpStatus.CONFLICT,
                status(v1(HttpRequest.PUT(GITHUB_BUILTIN, Map.of("family", "github")))));
        assertEquals(HttpStatus.CONFLICT, status(v1(HttpRequest.DELETE(GITHUB_BUILTIN))));

        String name = unique("del-");
        putIssuer(name);
        assertEquals(HttpStatus.NO_CONTENT, status(v1(HttpRequest.DELETE("/api/v1/admin/issuers/" + name))));
        assertEquals(HttpStatus.NOT_FOUND, status(v1(HttpRequest.GET("/api/v1/admin/issuers/" + name))));
        assertEquals(HttpStatus.NO_CONTENT, status(v1(HttpRequest.DELETE("/api/v1/admin/issuers/" + name))));
    }

    @Test
    void theKeyIsRequired() {
        assertEquals(HttpStatus.UNAUTHORIZED,
                status(HttpRequest.GET("/api/v1/admin/issuers").accept(MediaType.APPLICATION_JSON)));
    }
}
