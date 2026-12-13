package dev.credroster.web.api;

import dev.credroster.job.JobRunner;
import dev.credroster.support.ApiTestSupport;
import dev.credroster.support.FakeGitHub;
import dev.credroster.support.FakeSource;
import io.micronaut.context.annotation.Property;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpStatus;
import io.micronaut.test.extensions.junit5.annotation.MicronautTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Offboarding a person: access ends, tokens and credentials are revoked, and the report says what needs doing. */
@MicronautTest(transactional = false)
@Property(name = "credroster.default-org.admins", value = "off-admin@example.com")
class OffboardingApiTest extends ApiTestSupport {

    static final String ADMIN = "off-admin@example.com";
    static FakeSource service;
    static FakeGitHub github;

    @Inject JobRunner jobs;

    @BeforeAll
    static void start() throws Exception {
        service = new FakeSource();
        service.accept("api-key-1");
        github = new FakeGitHub();
        github.token("ghp_leaver", "leaver-gh");
    }

    @AfterAll
    static void stop() {
        service.close();
        github.close();
    }

    String spec(String name, String source) {
        return (String) json(post("/api/specs", Map.of("name", name, "source", source, "scopes", List.of(),
                "allowUnverified", "apikey".equals(source)), ADMIN, null)).get("id");
    }

    String userId(String email) {
        return (String) jsonList(get("/api/admin/users", ADMIN, null)).stream()
                .filter(u -> email.equals(u.get("email"))).findFirst().orElseThrow().get("id");
    }

    @Test
    @SuppressWarnings("unchecked")
    void offboardingEndsAccessRevokesEverythingAndReportsWhatNeedsANewOwner() {
        json(put("/api/admin/settings/secret-store", Map.of("mode", "MEMORY"), ADMIN, null));
        json(put("/api/admin/sources/apikey", Map.of("settings", Map.of("probeUrl", service.probeUrl())), ADMIN,
                null));
        json(put("/api/admin/sources/github", Map.of("baseUrl", github.baseUrl(), "settings", Map.of()), ADMIN,
                null));
        String leaver = unique("leaver") + "@example.com";
        String apiSpec = spec(unique("Deploy key "), "apikey");
        String ghSpec = spec(unique("Packages "), "github");

        json(post("/api/credentials", Map.of("specId", apiSpec, "value", "api-key-1"), leaver, null));
        json(post("/api/credentials", Map.of("specId", ghSpec, "value", "ghp_leaver"), leaver, null));
        jobs.runDue();
        Map<String, Object> ci = json(post("/api/tokens", Map.of("application", "ci", "specIds",
                List.of(apiSpec, ghSpec), "hours", 1), leaver, null));
        json(post("/api/tokens", Map.of("application", "deploy", "specIds", List.of(apiSpec), "hours", 1), leaver,
                null));
        assertEquals(HttpStatus.OK, status(HttpRequest.GET("/api/v1/credentials").bearerAuth((String) ci.get("value"))));

        String id = userId(leaver);
        Map<String, Object> result = json(post("/api/admin/users/" + id + "/offboard", Map.of(), ADMIN, null));
        Map<String, Object> report = (Map<String, Object>) result.get("report");

        List<Map<String, Object>> credentials = (List<Map<String, Object>>) report.get("credentials");
        assertEquals(2, credentials.size());
        Map<String, String> bySource = new java.util.HashMap<>();
        credentials.forEach(c -> bySource.put((String) c.get("source"), (String) c.get("result")));
        assertEquals("REQUESTED", bySource.get("github"));
        assertEquals("UNSUPPORTED", bySource.get("apikey"), "the API key source has no revokeUrl");
        assertEquals(1, ((Number) result.get("toRevokeByHand")).intValue());
        assertTrue(github.revoked().contains("ghp_leaver"));

        List<Map<String, Object>> tokens = (List<Map<String, Object>>) report.get("tokens");
        assertEquals(2, tokens.size());
        assertTrue(tokens.stream().allMatch(t -> Boolean.TRUE.equals(t.get("revoked"))));

        List<Map<String, Object>> affected = (List<Map<String, Object>>) report.get("affected");
        assertEquals(3, affected.size(), "ci reads both specs, deploy reads one");
        assertTrue(affected.stream().anyMatch(a -> "deploy".equals(a.get("application"))));

        // Access has ended.
        assertEquals(HttpStatus.FORBIDDEN, status(get("/api/context", leaver, null)));
        assertEquals(HttpStatus.UNAUTHORIZED, status(HttpRequest.GET("/api/v1/credentials")
                .bearerAuth((String) ci.get("value"))));

        // The report is kept.
        List<Map<String, Object>> kept = jsonList(get("/api/admin/offboardings?user=" + id, ADMIN, null));
        assertEquals(1, kept.size());
        assertEquals(result.get("id"), json(get("/api/admin/offboardings/" + result.get("id"), ADMIN, null))
                .get("id"));
        assertTrue(auditEntries(get("/api/admin/audit?limit=500", ADMIN, null)).stream()
                .anyMatch(e -> "USER_OFFBOARDED".equals(e.get("action"))));
    }

    @Test
    void onlyAdminsOffboardAndNotThemselves() {
        json(get("/api/context", ADMIN, null));
        assertEquals(HttpStatus.BAD_REQUEST, status(post("/api/admin/users/" + userId(ADMIN) + "/offboard",
                Map.of(), ADMIN, null)));
        String member = unique("m") + "@example.com";
        String other = unique("o") + "@example.com";
        json(get("/api/context", member, null));
        json(get("/api/context", other, null));
        assertEquals(HttpStatus.FORBIDDEN, status(post("/api/admin/users/" + userId(other) + "/offboard", Map.of(),
                member, null)));
    }
}
