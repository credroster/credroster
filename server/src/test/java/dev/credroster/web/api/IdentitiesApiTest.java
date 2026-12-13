package dev.credroster.web.api;

import dev.credroster.job.JobRunner;
import dev.credroster.org.DefaultOrganization;
import dev.credroster.org.OrganizationService;
import dev.credroster.support.ApiTestSupport;
import dev.credroster.support.FakeSource;
import io.micronaut.context.annotation.Property;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import io.micronaut.test.extensions.junit5.annotation.MicronautTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Identities: one place for a service identity, what can authenticate as it, and what looks wrong. */
@MicronautTest(transactional = false)
@Property(name = "credroster.default-org.admins", value = "id-admin@example.com")
class IdentitiesApiTest extends ApiTestSupport {

    static final String ADMIN = "id-admin@example.com";
    static FakeSource service;

    @Inject JobRunner jobs;
    @Inject OrganizationService organizations;
    @Inject DefaultOrganization defaultOrganization;

    @BeforeAll
    static void start() throws Exception {
        service = new FakeSource();
        service.accept("id-key");
    }

    @AfterAll
    static void stop() {
        service.close();
    }

    String spec() {
        json(put("/api/admin/settings/secret-store", Map.of("mode", "MEMORY"), ADMIN, null));
        json(put("/api/admin/sources/apikey", Map.of("settings", Map.of("probeUrl", service.probeUrl())), ADMIN, null));
        return (String) json(post("/api/specs", Map.of("name", unique("Deploy key "), "source", "apikey", "scopes",
                List.of(), "allowUnverified", true), ADMIN, null)).get("id");
    }

    Map<String, Object> identity(String name) {
        return json(post("/api/admin/identities", Map.of("name", name), ADMIN, null));
    }

    Map<String, Object> trust(String name, String specId) {
        Map<String, Object> t = new HashMap<>();
        t.put("name", name);
        t.put("issuer", "https://token.actions.githubusercontent.com");
        t.put("audience", "https://credroster.example.com");
        t.put("claims", Map.of("repository", "acme/api"));
        t.put("specIds", List.of(specId));
        t.put("enabled", true);
        return t;
    }

    List<String> codes(Map<String, Object> identity) {
        return ((List<Map<String, Object>>) identity.get("warnings")).stream().map(w -> (String) w.get("code")).toList();
    }

    Map<String, Object> get(String id) {
        return json(get("/api/admin/identities/" + id, ADMIN, null));
    }

    @Test
    void anIdentityIsCreatedListedAndNamedOnce() {
        String name = unique("ci-");
        Map<String, Object> created = identity(name);
        assertEquals(name, created.get("name"));
        assertEquals(true, created.get("active"));
        assertEquals(0, ((Number) created.get("credentials")).intValue());
        assertEquals(0, ((Number) created.get("trustPolicies")).intValue());
        assertEquals(List.of(), created.get("warnings"));

        assertTrue(jsonList(get("/api/admin/identities", ADMIN, null)).stream().anyMatch(i -> name.equals(i.get("name"))));
        assertEquals(HttpStatus.CONFLICT, status(post("/api/admin/identities", Map.of("name", name.toUpperCase()), ADMIN,
                null)), "names are unique, whatever the case");
        assertEquals(HttpStatus.BAD_REQUEST, status(post("/api/admin/identities", Map.of("name", " "), ADMIN, null)));
        assertEquals(HttpStatus.FORBIDDEN, status(post("/api/admin/identities", Map.of("name", unique("x-")),
                "member@example.com", null)));
        assertEquals(HttpStatus.FORBIDDEN, status(get("/api/admin/identities", "member@example.com", null)));
    }

    @Test
    void peopleAndSystemAccountsAreNotIdentities() {
        String person = unique("p") + "@example.com";
        json(get("/api/context", person, null));
        organizations.systemActor(defaultOrganization.get().id(), "Identity provider (SCIM)");

        assertTrue(jsonList(get("/api/admin/identities", ADMIN, null)).stream()
                .noneMatch(i -> "Identity provider (SCIM)".equals(i.get("name")) || person.equals(i.get("name"))));
        assertTrue(jsonList(get("/api/admin/users", ADMIN, null)).stream()
                .noneMatch(u -> "Identity provider (SCIM)".equals(u.get("name"))), "a system account is never listed");
        String personId = (String) jsonList(get("/api/admin/users", ADMIN, null)).stream()
                .filter(u -> person.equals(u.get("email"))).findFirst().orElseThrow().get("id");
        assertEquals(HttpStatus.NOT_FOUND, status(get("/api/admin/identities/" + personId, ADMIN, null)),
                "a person is not an identity");
    }

    @Test
    void anIdentityAndItsFirstTrustPolicyAreCreatedTogetherOrNotAtAll() {
        String specId = spec();
        String name = unique("api-");
        Map<String, Object> body = new HashMap<>();
        body.put("name", name);
        body.put("trust", trust(name + "-main", specId));
        Map<String, Object> created = json(post("/api/admin/identities", body, ADMIN, null));
        assertEquals(1, ((Number) created.get("trustPolicies")).intValue());
        Map<String, Object> policy = jsonList(get("/api/admin/workloads", ADMIN, null)).stream()
                .filter(p -> (name + "-main").equals(p.get("name"))).findFirst().orElseThrow();
        assertEquals(created.get("id"), policy.get("userId"));

        // A trust policy that is not valid leaves no identity behind.
        String broken = unique("broken-");
        Map<String, Object> bad = new HashMap<>();
        bad.put("name", broken);
        Map<String, Object> noClaims = trust(broken, specId);
        noClaims.put("claims", Map.of());
        bad.put("trust", noClaims);
        assertEquals(HttpStatus.BAD_REQUEST, status(post("/api/admin/identities", bad, ADMIN, null)));
        assertTrue(jsonList(get("/api/admin/identities", ADMIN, null)).stream()
                .noneMatch(i -> broken.equals(i.get("name"))), "nothing was created");
    }

    @Test
    void warningsSayWhatLooksWrong() {
        String specId = spec();
        String name = unique("warn-");
        Map<String, Object> body = new HashMap<>();
        body.put("name", name);
        body.put("trust", trust(name, specId));
        Map<String, Object> created = json(post("/api/admin/identities", body, ADMIN, null));
        String id = (String) created.get("id");

        // A policy that names a spec the identity holds nothing for.
        assertEquals(List.of("POLICY_SPEC_NOT_HELD"), codes(created));
        Map<String, Object> w = ((List<Map<String, Object>>) created.get("warnings")).get(0);
        assertEquals(specId, w.get("specId"));
        assertTrue(((String) w.get("message")).contains("404"), "it says what the workload would see");

        // Holding the credential clears it.
        json(post("/api/credentials", Map.of("specId", specId, "value", "id-key", "as", id), ADMIN, null));
        jobs.runDue();
        Map<String, Object> held = get(id);
        assertEquals(List.of(), codes(held));
        assertEquals(1, ((Number) held.get("credentials")).intValue());

        // Disable the only policy: the credential has no way to be read.
        Map<String, Object> policy = jsonList(get("/api/admin/workloads", ADMIN, null)).stream()
                .filter(p -> id.equals(p.get("userId"))).findFirst().orElseThrow();
        Map<String, Object> off = new HashMap<>(Map.of("name", policy.get("name"), "issuer", policy.get("issuer"),
                "audience", policy.get("audience"), "claims", policy.get("claims"), "userId", id, "specIds",
                policy.get("specIds"), "enabled", false));
        json(put("/api/admin/workloads/" + policy.get("id"), off, ADMIN, null));
        assertEquals(List.of("CREDENTIAL_UNREAD"), codes(get(id)));

        // An exchange token covering it counts as a way to read it.
        json(post("/api/tokens", Map.of("application", "billing", "specIds", List.of(specId), "hours", 1, "as", id),
                ADMIN, null));
        Map<String, Object> withToken = get(id);
        assertEquals(List.of(), codes(withToken));
        assertEquals(1, ((Number) withToken.get("activeTokens")).intValue());

        // An enabled policy on a deactivated identity.
        off.put("enabled", true);
        json(put("/api/admin/workloads/" + policy.get("id"), off, ADMIN, null));
        json(post("/api/admin/users/" + id + "/status", Map.of("status", "DEACTIVATED"), ADMIN, null));
        Map<String, Object> deactivated = get(id);
        assertEquals(false, deactivated.get("active"));
        assertTrue(codes(deactivated).contains("POLICY_IDENTITY_OFF"), codes(deactivated).toString());
    }

    @Test
    void anIdentityIsRenamedAndCanOnlyBeDeactivated() {
        String name = unique("old-");
        String other = unique("other-");
        identity(other);
        String id = (String) identity(name).get("id");

        String renamed = unique("new-");
        assertEquals(renamed, json(put("/api/admin/identities/" + id, Map.of("name", renamed), ADMIN, null)).get("name"));
        assertEquals(HttpStatus.CONFLICT, status(put("/api/admin/identities/" + id, Map.of("name", other), ADMIN, null)),
                "another identity already has that name");
        assertEquals(HttpStatus.BAD_REQUEST, status(put("/api/admin/identities/" + id, Map.of("name", ""), ADMIN, null)));
        assertTrue(auditEntries(get("/api/admin/audit?limit=500", ADMIN, null)).stream()
                .anyMatch(e -> "USER_RENAMED".equals(e.get("action")) && renamed.equals(e.get("detail"))));

        HttpResponse<String> delete = raw(HttpRequest.DELETE("/api/admin/identities/" + id).header("X-Test-User", ADMIN)
                .header("X-Requested-With", "test"));
        assertTrue(delete.getStatus().getCode() >= 400, "there is no way to delete an identity: " + delete.getStatus());
        assertFalse(jsonList(get("/api/admin/identities", ADMIN, null)).stream()
                .noneMatch(i -> id.equals(i.get("id"))), "it is still there");

        json(post("/api/admin/users/" + id + "/status", Map.of("status", "DEACTIVATED"), ADMIN, null));
        assertEquals(false, get(id).get("active"));
        json(post("/api/admin/users/" + id + "/status", Map.of("status", "ACTIVE"), ADMIN, null));
        assertEquals(true, get(id).get("active"));
    }
}
