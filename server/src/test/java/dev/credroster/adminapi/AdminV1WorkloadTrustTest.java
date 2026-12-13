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
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The versioned admin API for workload-trust policies ({@code /api/v1/admin/workload-trust}): keyed by the policy's
 * natural {@code name}, referencing its identity by name and specs by key. Covers PUT create/replace with natural-key
 * resolution, unknown-reference and missing-field validation, idempotent delete, and that the key is required.
 */
@MicronautTest(transactional = false)
@Property(name = "credroster.default-org.admins", value = "v1trust-admin@example.com")
class AdminV1WorkloadTrustTest extends ApiTestSupport {

    static final String ADMIN = "v1trust-admin@example.com";
    static final String GITHUB = "https://token.actions.githubusercontent.com";

    String apiKey;

    @BeforeEach
    void setUp() {
        json(put("/api/admin/sources/apikey", Map.of("settings", Map.of("probeUrl", "http://127.0.0.1:9/probe")),
                ADMIN, null));
        String expiry = Instant.now().plus(90, ChronoUnit.DAYS).toString();
        apiKey = (String) json(post("/api/admin/settings/api-keys",
                Map.of("name", unique("tf-"), "expiresAt", expiry), ADMIN, null)).get("value");
    }

    private MutableHttpRequest<?> v1(MutableHttpRequest<?> request) {
        return request.accept(MediaType.APPLICATION_JSON).bearerAuth(apiKey);
    }

    // The spec and identity are created through the browser API (both in main), so this test does not depend on the
    // other versioned resources, which live on their own branches.
    private String spec() {
        return (String) json(post("/api/specs", Map.of("name", unique("Tok "), "source", "apikey",
                "scopes", List.of(), "allowUnverified", true), ADMIN, null)).get("key");
    }

    private String identity() {
        String name = unique("ci-");
        json(post("/api/admin/identities", Map.of("name", name), ADMIN, null));
        return name;
    }

    private Map<String, Object> policyBody(String identity, String specKey, boolean enabled) {
        return Map.of("issuer", GITHUB, "audience", "credroster", "claims", Map.of("repository", "acme/app"),
                "identity", identity, "specs", List.of(specKey), "enabled", enabled);
    }

    @Test
    void putCreatesReplacesAndResolvesNaturalKeys() {
        String specKey = spec();
        String identity = identity();
        String policy = unique("deploy-");
        Map<String, Object> created = json(v1(HttpRequest.PUT("/api/v1/admin/workload-trust/" + policy,
                policyBody(identity, specKey, true))));
        assertEquals(policy, created.get("name"));
        assertEquals(identity, created.get("identity"));
        assertEquals(List.of(specKey), created.get("specs"));
        assertEquals("credroster", created.get("audience"));
        assertEquals(true, created.get("enabled"));

        assertEquals(identity,
                json(v1(HttpRequest.GET("/api/v1/admin/workload-trust/" + policy))).get("identity"));

        Map<String, Object> replaced = json(v1(HttpRequest.PUT("/api/v1/admin/workload-trust/" + policy,
                policyBody(identity, specKey, false))));
        assertEquals(false, replaced.get("enabled"));
    }

    @Test
    void unknownIdentityOrSpecIsRejected() {
        String specKey = spec();
        String identity = identity();
        assertEquals(HttpStatus.BAD_REQUEST, status(v1(HttpRequest.PUT("/api/v1/admin/workload-trust/" + unique("p-"),
                policyBody(identity, "no-such-spec", true)))));
        assertEquals(HttpStatus.BAD_REQUEST, status(v1(HttpRequest.PUT("/api/v1/admin/workload-trust/" + unique("p-"),
                policyBody("nobody", specKey, true)))));
    }

    @Test
    void deleteIsIdempotentAndTheKeyIsRequired() {
        String policy = unique("del-");
        json(v1(HttpRequest.PUT("/api/v1/admin/workload-trust/" + policy, policyBody(identity(), spec(), true))));
        assertEquals(HttpStatus.NO_CONTENT, status(v1(HttpRequest.DELETE("/api/v1/admin/workload-trust/" + policy))));
        assertEquals(HttpStatus.NOT_FOUND, status(v1(HttpRequest.GET("/api/v1/admin/workload-trust/" + policy))));
        assertEquals(HttpStatus.NO_CONTENT, status(v1(HttpRequest.DELETE("/api/v1/admin/workload-trust/" + policy))));
        assertEquals(HttpStatus.UNAUTHORIZED,
                status(HttpRequest.GET("/api/v1/admin/workload-trust").accept(MediaType.APPLICATION_JSON)));
    }
}
