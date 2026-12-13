package dev.credroster.web.api;

import dev.credroster.job.JobRunner;
import dev.credroster.support.ApiTestSupport;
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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Which applications depend on which credentials, per person and per spec. */
@MicronautTest(transactional = false)
@Property(name = "credroster.default-org.admins", value = "deps-admin@example.com")
class DependencyApiTest extends ApiTestSupport {

    static final String ADMIN = "deps-admin@example.com";
    static FakeSource service;

    @Inject JobRunner jobs;

    @BeforeAll
    static void start() throws Exception {
        service = new FakeSource();
        for (String key : List.of("a-1", "a-2", "b-1")) {
            service.accept(key);
        }
    }

    @AfterAll
    static void stop() {
        service.close();
    }

    String spec(String name) {
        return (String) json(post("/api/specs", Map.of("name", name, "source", "apikey", "scopes", List.of(),
                "allowUnverified", true), ADMIN, null)).get("id");
    }

    String credential(String user, String specId, String value) {
        String id = (String) json(post("/api/credentials", Map.of("specId", specId, "value", value), user, null))
                .get("id");
        jobs.runDue();
        return id;
    }

    Map<String, Object> token(String user, String application, List<String> specIds) {
        return json(post("/api/tokens", Map.of("application", application, "specIds", specIds, "hours", 1), user,
                null));
    }

    void read(String tokenValue, String specKey) {
        http.toBlocking().retrieve(HttpRequest.GET("/api/v1/credentials/" + specKey).bearerAuth(tokenValue));
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> usageOf(List<Map<String, Object>> usage, String specId) {
        return usage.stream().filter(u -> specId.equals(u.get("specId"))).findFirst().orElseThrow();
    }

    @SuppressWarnings("unchecked")
    static List<Map<String, Object>> dependents(Map<String, Object> usage) {
        return (List<Map<String, Object>>) usage.get("dependents");
    }

    @Test
    void showsWhichApplicationsReadEachCredentialAndWhatAPersonsDepartureWouldStop() {
        json(put("/api/admin/settings/secret-store", Map.of("mode", "MEMORY"), ADMIN, null));
        json(put("/api/admin/sources/apikey", Map.of("settings", Map.of("probeUrl", service.probeUrl())), ADMIN,
                null));
        String alice = unique("alice") + "@example.com";
        String a = spec(unique("Deploy key "));
        String b = spec(unique("Registry "));
        String c = spec(unique("Never added "));
        String aKey = (String) jsonList(get("/api/specs", ADMIN, null)).stream().filter(s -> a.equals(s.get("id")))
                .findFirst().orElseThrow().get("key");

        credential(alice, a, "a-1");
        credential(alice, b, "b-1");
        Map<String, Object> ci = token(alice, "ci", List.of(a, b, c));
        Map<String, Object> deploy = token(alice, "deploy", List.of(a));
        Map<String, Object> old = token(alice, "old-job", List.of(a));
        assertTrue(status(post("/api/tokens/" + ((Map<?, ?>) old.get("token")).get("id") + "/revoke", Map.of(), alice,
                null)).getCode() < 300);

        read((String) ci.get("value"), aKey);
        read((String) ci.get("value"), aKey);
        read((String) deploy.get("value"), aKey);

        // A new value replaces the old one; reads already counted still belong to the spec.
        credential(alice, a, "a-2");
        read((String) deploy.get("value"), aKey);

        List<Map<String, Object>> usage = jsonList(get("/api/credentials/usage", alice, null));
        List<Map<String, Object>> onA = dependents(usageOf(usage, a));
        assertEquals(List.of("ci", "deploy", "old-job"), onA.stream().map(d -> d.get("application")).toList(),
                "active tokens first, most recently read first; revoked ones last");
        Map<String, Object> deployOnA = onA.stream().filter(d -> "deploy".equals(d.get("application"))).findFirst()
                .orElseThrow();
        assertEquals(2, ((Number) deployOnA.get("recentReads")).intValue());
        assertEquals(2, ((Number) onA.get(0).get("recentReads")).intValue());
        assertEquals("REVOKED", onA.get(2).get("status"));
        assertEquals("ACTIVE", ((Map<?, ?>) usageOf(usage, a).get("current")).get("state"));

        Map<String, Object> onB = dependents(usageOf(usage, b)).get(0);
        assertEquals("ci", onB.get("application"));
        assertEquals(0, ((Number) onB.get("recentReads")).intValue());
        assertNull(onB.get("lastReadAt"));
        assertNull(usageOf(usage, c).get("current"), "a spec a token covers but nobody has added yet is listed too");

        String aliceId = (String) jsonList(get("/api/admin/users", ADMIN, null)).stream()
                .filter(u -> alice.equals(u.get("email"))).findFirst().orElseThrow().get("id");
        Map<String, Object> impact = json(get("/api/admin/users/" + aliceId + "/impact", ADMIN, null));
        assertEquals(List.of("ci", "deploy"), impact.get("applications"));
        assertEquals(2, ((Number) impact.get("activeTokens")).intValue());
        assertEquals(3, ((List<?>) impact.get("specs")).size());
        assertEquals(30, ((Number) impact.get("recentReadDays")).intValue());
    }

    @Test
    void impactIsForAdminsOnly() {
        String member = unique("member") + "@example.com";
        json(get("/api/context", member, null));
        String id = (String) jsonList(get("/api/admin/users", ADMIN, null)).stream()
                .filter(u -> member.equals(u.get("email"))).findFirst().orElseThrow().get("id");
        assertEquals(HttpStatus.FORBIDDEN, status(get("/api/admin/users/" + id + "/impact", member, null)));
        assertTrue(jsonList(get("/api/credentials/usage", member, null)).isEmpty());
    }
}
