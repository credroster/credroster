package dev.credroster.web.api;

import dev.credroster.job.JobRunner;
import dev.credroster.support.ApiTestSupport;
import dev.credroster.support.FakeSource;
import io.micronaut.context.annotation.Property;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.MutableHttpRequest;
import io.micronaut.test.extensions.junit5.annotation.MicronautTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Admins add several API key sources, each with its own probe, from a preset or blank. */
@MicronautTest(transactional = false)
@Property(name = "credroster.default-org.admins", value = "keys-admin@example.com")
class ApiKeySourcesApiTest extends ApiTestSupport {

    static final String ADMIN = "keys-admin@example.com";
    static FakeSource service;

    @Inject JobRunner jobs;

    @BeforeAll
    static void start() throws Exception {
        service = new FakeSource();
        service.accept("raw-key-1");
    }

    @AfterAll
    static void stop() {
        service.close();
    }

    MutableHttpRequest<?> delete(String path) {
        return HttpRequest.DELETE(path).header(dev.credroster.support.TestAuthenticationFetcher.HEADER, ADMIN)
                .header("X-Requested-With", "credroster");
    }

    @Test
    void presetsAreOffered() {
        List<Map<String, Object>> presets = jsonList(get("/api/admin/sources/presets", ADMIN, null));
        Map<String, Object> openai = presets.stream().filter(p -> "openai".equals(p.get("id"))).findFirst()
                .orElseThrow();
        assertEquals("OpenAI", openai.get("name"));
        assertEquals("https://api.openai.com/v1/models", ((Map<?, ?>) openai.get("settings")).get("probeUrl"));
    }

    @Test
    void aSourceIsCreatedFromAPresetAndListedNextToTheBuiltInOnes() {
        String key = unique("ai-");
        Map<String, Object> created = json(post("/api/admin/sources/apikey",
                Map.of("key", key, "preset", "anthropic"), ADMIN, null));
        assertEquals("apikey:" + key, created.get("id"));
        assertEquals("Anthropic", created.get("name"));
        assertEquals("apikey", created.get("kind"));
        Map<?, ?> settings = (Map<?, ?>) created.get("settings");
        assertEquals("x-api-key", settings.get("authHeader"));
        assertEquals("2023-06-01", settings.get("header.anthropic-version"));

        assertEquals(false, ((Map<?, ?>) created.get("scopes")).get("checked"), "API keys have no scopes");

        List<Map<String, Object>> all = jsonList(get("/api/admin/sources", ADMIN, null));
        Map<String, Object> github = all.stream().filter(p -> "github".equals(p.get("id"))).findFirst().orElseThrow();
        assertEquals("builtin", github.get("kind"));
        Map<?, ?> scopes = (Map<?, ?>) github.get("scopes");
        assertEquals(true, scopes.get("checked"));
        assertTrue(((List<?>) scopes.get("groups")).stream().map(g -> (Map<?, ?>) g).anyMatch(g ->
                "repo".equals(g.get("parent")) && ((List<?>) g.get("scopes")).contains("repo:status")));
        assertTrue(all.stream().anyMatch(p -> ("apikey:" + key).equals(p.get("id"))));

        assertEquals(HttpStatus.CONFLICT, status(post("/api/admin/sources/apikey",
                Map.of("key", key, "preset", "anthropic"), ADMIN, null)));
    }

    @Test
    void badRequestsAreRefused() {
        assertEquals(HttpStatus.BAD_REQUEST, status(post("/api/admin/sources/apikey",
                Map.of("key", "Not OK", "name", "x"), ADMIN, null)));
        assertEquals(HttpStatus.BAD_REQUEST, status(post("/api/admin/sources/apikey",
                Map.of("key", unique("p-"), "preset", "no-such-preset"), ADMIN, null)));
        assertEquals(HttpStatus.BAD_REQUEST, status(post("/api/admin/sources/apikey",
                Map.of("key", unique("p-")), ADMIN, null)), "a blank source needs a name");
        assertEquals(HttpStatus.FORBIDDEN, status(post("/api/admin/sources/apikey",
                Map.of("key", unique("p-"), "name", "x"), unique("m") + "@example.com", null)));
        assertEquals(HttpStatus.NOT_FOUND, status(put("/api/admin/sources/apikey:" + unique("none-"),
                Map.of("settings", Map.of("probeUrl", "https://example.com")), ADMIN, null)));
        assertEquals(HttpStatus.BAD_REQUEST, status(post("/api/specs", Map.of("name", unique("s"),
                "source", "apikey:" + unique("none-"), "scopes", List.of(), "allowUnverified", true), ADMIN, null)));
    }

    @Test
    void eachSourceProbesWithItsOwnSettingsAndCanBeDeletedOnceUnused() {
        // Tests run without OpenBao: keep this organization's values in memory.
        json(put("/api/admin/settings/secret-store", Map.of("mode", "MEMORY"), ADMIN, null));
        String key = unique("internal-");
        String id = "apikey:" + key;
        json(post("/api/admin/sources/apikey", Map.of("key", key, "name", "Internal API"), ADMIN, null));
        // An empty authScheme is kept, and means the key is sent on its own.
        Map<String, Object> saved = json(put("/api/admin/sources/" + id, Map.of("settings",
                Map.of("name", "Internal API", "probeUrl", service.probeUrl(), "authScheme", "")), ADMIN, null));
        assertEquals("", ((Map<?, ?>) saved.get("settings")).get("authScheme"));

        Map<String, Object> spec = json(post("/api/specs", Map.of("name", unique("internal key "),
                "source", id, "scopes", List.of(), "allowUnverified", true), ADMIN, null));
        Map<String, Object> credential = json(post("/api/credentials", Map.of("specId", spec.get("id"),
                "value", "raw-key-1"), ADMIN, null));
        jobs.runDue();
        Map<String, Object> checked = json(get("/api/credentials/" + credential.get("id"), ADMIN, null));
        assertEquals("ACTIVE", checked.get("state"), String.valueOf(checked.get("reason")));

        assertEquals(HttpStatus.CONFLICT, status(delete("/api/admin/sources/" + id)));
        json(post("/api/credentials/" + credential.get("id") + "/revoke", Map.of(), ADMIN, null));
        assertEquals(HttpStatus.CONFLICT, status(delete("/api/admin/sources/" + id)),
                "the spec still uses it even with no live credentials");
        assertEquals(HttpStatus.NOT_FOUND, status(delete("/api/admin/sources/github")),
                "built-in sources cannot be deleted");
    }
}
