package dev.credroster.web.api;

import dev.credroster.job.JobRunner;
import dev.credroster.support.ApiTestSupport;
import dev.credroster.support.FakeSource;
import dev.credroster.support.FakeStoreBackend;
import io.micronaut.context.annotation.Property;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import io.micronaut.test.extensions.junit5.annotation.MicronautTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** An organization keeps its values in a secret store backend chosen and configured on the Settings page. */
@MicronautTest(transactional = false)
@Property(name = "credroster.default-org.admins", value = "store-admin@example.com")
class StoreBackendApiTest extends ApiTestSupport {

    static final String ADMIN = "store-admin@example.com";
    static FakeSource service;

    @Inject JobRunner jobs;

    @BeforeAll
    static void start() throws Exception {
        service = new FakeSource();
        service.accept("kept-in-fake");
    }

    @AfterAll
    static void stop() {
        service.close();
    }

    Map<String, Object> store(Map<String, Object> body) {
        return section(json(put("/api/admin/settings/secret-store", body, ADMIN, null)), "secretStore");
    }

    @Test
    @SuppressWarnings("unchecked")
    void aBackendIsDescribedVerifiedSavedAndUsed() {
        // Start clean: in memory, then move to the backend.
        store(Map.of("mode", "MEMORY"));
        Map<String, Object> settings = json(get("/api/admin/settings", ADMIN, null));
        Map<String, Object> current = section(settings, "secretStore");
        assertTrue(((List<String>) current.get("availableModes")).contains("fake"));
        Map<String, Object> described = ((List<Map<String, Object>>) current.get("backends")).stream()
                .filter(b -> "fake".equals(b.get("type"))).findFirst().orElseThrow();
        assertEquals("Fake cloud store", described.get("name"));
        Map<String, Object> apiKey = ((List<Map<String, Object>>) described.get("fields")).stream()
                .filter(f -> "apiKey".equals(f.get("name"))).findFirst().orElseThrow();
        assertEquals(true, apiKey.get("secret"));
        assertEquals("auth=key", apiKey.get("onlyWhen"));

        HttpResponse<String> missing = raw(put("/api/admin/settings/secret-store", Map.of("mode", "fake",
                "settings", Map.of("auth", "key"), "secrets", Map.of("apiKey", "good")), ADMIN, null));
        assertEquals(HttpStatus.BAD_REQUEST, missing.getStatus());
        assertTrue(missing.body().contains("Region is required"));
        HttpResponse<String> refused = raw(put("/api/admin/settings/secret-store", Map.of("mode", "fake",
                "settings", Map.of("region", "eu-1"), "secrets", Map.of("apiKey", "bad")), ADMIN, null));
        assertEquals(HttpStatus.BAD_REQUEST, refused.getStatus());
        assertTrue(refused.body().contains("the fake store refused the API key"));
        // The key is only required for key authentication.
        assertEquals(HttpStatus.OK, status(put("/api/admin/settings/secret-store", Map.of("mode", "fake",
                "settings", Map.of("region", "eu-2", "auth", "ambient")), ADMIN, null)));

        Map<String, Object> saved = store(Map.of("mode", "fake", "settings", Map.of("region", "eu-1"),
                "secrets", Map.of("apiKey", "good")));
        assertEquals("fake", saved.get("mode"));
        assertEquals("eu-1", ((Map<?, ?>) saved.get("settings")).get("region"));
        assertEquals("key", ((Map<?, ?>) saved.get("settings")).get("auth"), "the default is saved");
        assertEquals(List.of("apiKey"), saved.get("secretsSet"));
        assertFalse(saved.toString().contains("good"), "secrets are never returned");

        // A credential's value goes to the backend.
        json(put("/api/admin/sources/apikey", Map.of("settings", Map.of("probeUrl", service.probeUrl())), ADMIN,
                null));
        String spec = (String) json(post("/api/specs", Map.of("name", unique("Fake stored "), "source", "apikey",
                "scopes", List.of(), "allowUnverified", true), ADMIN, null)).get("id");
        String alice = unique("alice") + "@example.com";
        String id = (String) json(post("/api/credentials", Map.of("specId", spec, "value", "kept-in-fake"), alice,
                null)).get("id");
        jobs.runDue();
        assertEquals("ACTIVE", json(get("/api/credentials/" + id, alice, null)).get("state"));
        assertTrue(FakeStoreBackend.STORES.get("eu-1").containsValue("kept-in-fake"));
        assertEquals("kept-in-fake", json(post("/api/credentials/" + id + "/reveal", Map.of(), alice, null))
                .get("value"));

        // Saving again with the secret left blank keeps it; but while values are stored the store is locked.
        HttpResponse<String> locked = raw(put("/api/admin/settings/secret-store", Map.of("mode", "fake",
                "settings", Map.of("region", "eu-3")), ADMIN, null));
        assertEquals(HttpStatus.CONFLICT, locked.getStatus());
        assertEquals(HttpStatus.OK, status(put("/api/admin/settings/secret-store", Map.of("mode", "fake",
                "settings", Map.of("region", "eu-1", "auth", "key")), ADMIN, null)), "no change, nothing to lock");

        json(post("/api/credentials/" + id + "/revoke", Map.of(), alice, null));
        assertFalse(FakeStoreBackend.STORES.get("eu-1").containsValue("kept-in-fake"), "revoking deletes it there");
        store(Map.of("mode", "MEMORY"));
    }

    @Test
    void connectivityCanBeTested() {
        // The in-memory store is always reachable.
        store(Map.of("mode", "MEMORY"));
        Map<String, Object> memory = json(post("/api/admin/settings/secret-store/test", Map.of(), ADMIN, null));
        assertEquals(true, memory.get("ok"));
        assertTrue(((String) memory.get("message")).contains("read back"));

        // A configured backend that answers reports reachable.
        store(Map.of("mode", "fake", "settings", Map.of("region", "eu-1"), "secrets", Map.of("apiKey", "good")));
        Map<String, Object> ok = json(post("/api/admin/settings/secret-store/test", Map.of(), ADMIN, null));
        assertEquals(true, ok.get("ok"));

        // A store that cannot be reached reports the reason instead of failing the request.
        FakeStoreBackend.unreachable = true;
        try {
            Map<String, Object> down = json(post("/api/admin/settings/secret-store/test", Map.of(), ADMIN, null));
            assertEquals(false, down.get("ok"));
            assertTrue(((String) down.get("message")).contains("could not be reached"));
        } finally {
            FakeStoreBackend.unreachable = false;
        }
        store(Map.of("mode", "MEMORY"));
    }

    @Test
    void testingTheStoreNeedsAnAdmin() {
        String member = unique("member") + "@example.com";
        json(post("/api/admin/users/person", Map.of("email", member, "admin", false), ADMIN, null));
        assertEquals(HttpStatus.FORBIDDEN, status(post("/api/admin/settings/secret-store/test", Map.of(),
                member, null)));
    }

    @Test
    void unknownModesAreRefused() {
        assertEquals(HttpStatus.BAD_REQUEST, status(put("/api/admin/settings/secret-store", Map.of("mode", "nope"),
                ADMIN, null)));
        assertEquals(HttpStatus.BAD_REQUEST, status(put("/api/admin/settings/secret-store", Map.of("mode", "BACKEND"),
                ADMIN, null)));
    }
}
