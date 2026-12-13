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
 * The versioned admin API for specs ({@code /api/v1/admin/specs}): a Terraform-shaped surface keyed by the spec's
 * natural {@code key}, authenticated with an admin API key. Covers PUT create-or-replace, read by key, the
 * source-is-immutable 409, idempotent delete, and that the key is required.
 */
@MicronautTest(transactional = false)
@Property(name = "credroster.default-org.admins", value = "v1spec-admin@example.com")
class AdminV1SpecsTest extends ApiTestSupport {

    static final String ADMIN = "v1spec-admin@example.com";

    String apiKey;

    @BeforeEach
    void setUp() {
        json(put("/api/admin/sources/apikey", Map.of("settings", Map.of("probeUrl", "http://127.0.0.1:9/probe")),
                ADMIN, null));
        String expiry = Instant.now().plus(90, ChronoUnit.DAYS).toString();
        Map<String, Object> created = json(post("/api/admin/settings/api-keys",
                Map.of("name", unique("tf-"), "expiresAt", expiry), ADMIN, null));
        apiKey = (String) created.get("value");
    }

    /** Builds a versioned-API request carrying the admin key and asking for JSON. */
    private MutableHttpRequest<?> v1(MutableHttpRequest<?> request) {
        return request.accept(MediaType.APPLICATION_JSON).bearerAuth(apiKey);
    }

    @Test
    void putCreatesThenReplacesByNaturalKey() {
        String key = unique("deploy-");
        Map<String, Object> created = json(v1(HttpRequest.PUT("/api/v1/admin/specs/" + key,
                Map.of("name", "Deploy " + key, "source", "apikey", "allowUnverified", true))));
        assertEquals(key, created.get("key"));
        assertEquals("apikey", created.get("source"));

        assertEquals("Deploy " + key, json(v1(HttpRequest.GET("/api/v1/admin/specs/" + key))).get("name"));
        assertTrue(jsonList(v1(HttpRequest.GET("/api/v1/admin/specs"))).stream()
                .anyMatch(s -> key.equals(s.get("key"))));

        Map<String, Object> replaced = json(v1(HttpRequest.PUT("/api/v1/admin/specs/" + key,
                Map.of("name", "Renamed " + key, "source", "apikey", "allowUnverified", true))));
        assertEquals("Renamed " + key, replaced.get("name"));
    }

    @Test
    void theSourceCannotChange() {
        String key = unique("src-");
        json(v1(HttpRequest.PUT("/api/v1/admin/specs/" + key,
                Map.of("name", "S " + key, "source", "apikey", "allowUnverified", true))));
        assertEquals(HttpStatus.CONFLICT, status(v1(HttpRequest.PUT("/api/v1/admin/specs/" + key,
                Map.of("name", "S " + key, "source", "github", "allowUnverified", true)))));
    }

    @Test
    void deleteIsIdempotentAndMissingReadsAre404() {
        String key = unique("del-");
        json(v1(HttpRequest.PUT("/api/v1/admin/specs/" + key,
                Map.of("name", "D " + key, "source", "apikey", "allowUnverified", true))));
        assertEquals(HttpStatus.NO_CONTENT, status(v1(HttpRequest.DELETE("/api/v1/admin/specs/" + key))));
        assertEquals(HttpStatus.NOT_FOUND, status(v1(HttpRequest.GET("/api/v1/admin/specs/" + key))));
        assertEquals(HttpStatus.NO_CONTENT, status(v1(HttpRequest.DELETE("/api/v1/admin/specs/" + key))));
    }

    @Test
    void theEndpointRequiresAKeyAndASourceToCreate() {
        assertEquals(HttpStatus.UNAUTHORIZED,
                status(HttpRequest.GET("/api/v1/admin/specs").accept(MediaType.APPLICATION_JSON)));
        assertEquals(HttpStatus.BAD_REQUEST, status(v1(HttpRequest.PUT("/api/v1/admin/specs/" + unique("nosrc-"),
                Map.of("name", "no source", "allowUnverified", true)))));
    }
}
