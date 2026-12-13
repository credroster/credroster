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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The versioned admin API for sources ({@code /api/v1/admin/sources}): keyed by source id. Covers creating,
 * configuring, reading and deleting an API-key source, that built-in sources are listed but cannot be deleted, and that
 * an unknown source reads 404 and the key is required.
 */
@MicronautTest(transactional = false)
@Property(name = "credroster.default-org.admins", value = "v1source-admin@example.com")
class AdminV1SourcesTest extends ApiTestSupport {

    static final String ADMIN = "v1source-admin@example.com";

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
    @SuppressWarnings("unchecked")
    void createConfigureReadAndDeleteAnApiKeySource() {
        String id = "apikey:" + unique("svc");
        Map<String, Object> created = json(v1(HttpRequest.PUT("/api/v1/admin/sources/" + id,
                Map.of("name", "My service", "settings", Map.of("probeUrl", "http://127.0.0.1:9/probe")))));
        assertEquals(id, created.get("id"));
        assertEquals("apikey", created.get("type"));
        // The display name is preserved through create + settings save, and is a separate field, not a setting.
        assertEquals("My service", created.get("name"));
        Map<String, Object> createdSettings = (Map<String, Object>) created.get("settings");
        assertEquals("http://127.0.0.1:9/probe", createdSettings.get("probeUrl"));
        assertFalse(createdSettings.containsKey("name"));

        Map<String, Object> read = json(v1(HttpRequest.GET("/api/v1/admin/sources/" + id)));
        assertEquals("apikey", read.get("type"));
        assertEquals("My service", read.get("name"));
        assertEquals("http://127.0.0.1:9/probe", ((Map<String, Object>) read.get("settings")).get("probeUrl"));

        List<Map<String, Object>> all = jsonList(v1(HttpRequest.GET("/api/v1/admin/sources")));
        assertTrue(all.stream().anyMatch(s -> id.equals(s.get("id"))));
        assertTrue(all.stream().anyMatch(s -> "github".equals(s.get("id")) && "builtin".equals(s.get("type"))));

        assertEquals(HttpStatus.NO_CONTENT, status(v1(HttpRequest.DELETE("/api/v1/admin/sources/" + id))));
        assertEquals(HttpStatus.NOT_FOUND, status(v1(HttpRequest.GET("/api/v1/admin/sources/" + id))));
        assertEquals(HttpStatus.NO_CONTENT, status(v1(HttpRequest.DELETE("/api/v1/admin/sources/" + id))));
    }

    @Test
    void builtInsCannotBeDeletedAndUnknownIs404() {
        assertEquals(HttpStatus.CONFLICT, status(v1(HttpRequest.DELETE("/api/v1/admin/sources/github"))));
        assertEquals(HttpStatus.NOT_FOUND, status(v1(HttpRequest.GET("/api/v1/admin/sources/" + unique("nope-")))));
        assertEquals(HttpStatus.UNAUTHORIZED,
                status(HttpRequest.GET("/api/v1/admin/sources").accept(MediaType.APPLICATION_JSON)));
    }
}
