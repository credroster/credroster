package dev.credroster.adminapi;

import dev.credroster.support.ApiTestSupport;
import dev.credroster.support.TestAuthenticationFetcher;
import io.micronaut.context.annotation.Property;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.MediaType;
import io.micronaut.http.MutableHttpRequest;
import io.micronaut.test.extensions.junit5.annotation.MicronautTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The admin API key that authenticates automation to the versioned admin API: created and revoked through the browser
 * admin API, then presented as a bearer token on {@code /api/v1/admin}. Covers accept, reject (unknown, missing,
 * browser-identity-only), revoke, expiry and audit.
 */
@MicronautTest(transactional = false)
@Property(name = "credroster.default-org.admins", value = "apikey-admin@example.com")
class AdminApiKeyTest extends ApiTestSupport {

    static final String ADMIN = "apikey-admin@example.com";

    @Inject AdminApiKeyRepository keys;

    /** Creates a key through the browser admin API and returns the shown-once value. */
    @SuppressWarnings("unchecked")
    private String createKey(String name) {
        String expiry = Instant.now().plus(90, ChronoUnit.DAYS).toString();
        Map<String, Object> created = json(post("/api/admin/settings/api-keys",
                Map.of("name", name, "expiresAt", expiry), ADMIN, null));
        Map<String, Object> key = (Map<String, Object>) created.get("key");
        assertEquals(name, key.get("name"));
        assertEquals("ACTIVE", key.get("status"));
        assertTrue(key.get("expiresAt") != null, "an expiry is returned");
        return (String) created.get("value");
    }

    @Test
    void requiresAnExpiry() {
        assertEquals(HttpStatus.BAD_REQUEST,
                status(post("/api/admin/settings/api-keys", Map.of("name", unique("no-expiry-")), ADMIN, null)));
    }

    private MutableHttpRequest<?> whoami() {
        return HttpRequest.GET("/api/v1/admin/whoami").accept(MediaType.APPLICATION_JSON);
    }

    @Test
    @SuppressWarnings("unchecked")
    void createsAKeyAndAuthenticatesWithIt() {
        String name = unique("terraform-");
        String value = createKey(name);
        assertTrue(value.startsWith("cat_"), "value should carry the cat_ prefix");

        // It is listed, active, and never returns the value.
        List<Map<String, Object>> listed = jsonList(get("/api/admin/settings/api-keys", ADMIN, null));
        Map<String, Object> mine = listed.stream().filter(k -> name.equals(k.get("name"))).findFirst().orElseThrow();
        assertEquals("ACTIVE", mine.get("status"));
        assertFalse(mine.containsValue(value));

        // The key authenticates on the versioned admin API, acting as its own service actor.
        Map<String, Object> who = json(whoami().bearerAuth(value));
        assertEquals("API key: " + name, who.get("actor"));
        assertEquals(true, who.get("admin"));
        assertTrue(who.get("organization") != null);

        // The creation is audited under API_KEY_CREATED.
        List<Map<String, Object>> audit = auditEntries(get("/api/admin/audit?limit=500", ADMIN, null));
        assertTrue(audit.stream().anyMatch(e -> "API_KEY_CREATED".equals(e.get("action"))));
    }

    @Test
    void refusesUnknownMissingAndBrowserIdentityOnlyRequests() {
        assertEquals(HttpStatus.UNAUTHORIZED, status(whoami()));
        assertEquals(HttpStatus.UNAUTHORIZED, status(whoami().bearerAuth("cat_not-a-real-key")));
        // A browser identity (the test's stand-in for a signed-in cookie) authenticates but lacks the API-key role, so
        // Micronaut Security forbids it on the versioned API.
        assertEquals(HttpStatus.FORBIDDEN,
                status(whoami().header(TestAuthenticationFetcher.HEADER, ADMIN)));
    }

    @Test
    @SuppressWarnings("unchecked")
    void revokingAKeyStopsIt() {
        String name = unique("rotate-");
        String value = createKey(name);
        assertEquals(HttpStatus.OK, status(whoami().bearerAuth(value)));

        Map<String, Object> listed = jsonList(get("/api/admin/settings/api-keys", ADMIN, null)).stream()
                .filter(k -> name.equals(k.get("name"))).findFirst().orElseThrow();
        String id = (String) listed.get("id");
        assertEquals(HttpStatus.NO_CONTENT, status(delete("/api/admin/settings/api-keys/" + id, ADMIN, null)));

        assertEquals(HttpStatus.UNAUTHORIZED, status(whoami().bearerAuth(value)));
        Map<String, Object> after = jsonList(get("/api/admin/settings/api-keys", ADMIN, null)).stream()
                .filter(k -> name.equals(k.get("name"))).findFirst().orElseThrow();
        assertEquals("REVOKED", after.get("status"));
    }

    @Test
    void refusesAnExpiredKey() {
        // Seed an organization, then insert a key whose expiry is already past, straight into the store.
        createKey(unique("seed-"));
        UUID orgId = keys.findAll().iterator().next().organizationId();
        Instant now = Instant.now();
        String value = "cat_" + UUID.randomUUID();
        keys.save(new AdminApiKey(UUID.randomUUID(), orgId, "expired", AdminApiKeyService.hash(value),
                AdminApiKeyService.SCOPE_ADMIN, null, now.minus(2, ChronoUnit.HOURS), now.minus(1, ChronoUnit.HOURS),
                null, false));

        assertEquals(HttpStatus.UNAUTHORIZED, status(whoami().bearerAuth(value)));
    }

    /** A GET helper for the browser API (ApiTestSupport only offers get/post/put). */
    private MutableHttpRequest<?> delete(String path, String user, String orgCode) {
        MutableHttpRequest<?> request = HttpRequest.DELETE(path).header("X-Requested-With", "credroster");
        if (user != null) {
            request = request.header(TestAuthenticationFetcher.HEADER, user);
        }
        if (orgCode != null) {
            request = request.header(ORG_HEADER, orgCode);
        }
        return request;
    }
}
