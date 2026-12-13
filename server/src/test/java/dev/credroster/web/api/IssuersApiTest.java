package dev.credroster.web.api;

import dev.credroster.support.ApiTestSupport;
import dev.credroster.support.TestAuthenticationFetcher;
import io.micronaut.context.annotation.Property;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.MutableHttpRequest;
import io.micronaut.http.client.exceptions.HttpClientResponseException;
import io.micronaut.test.extensions.junit5.annotation.MicronautTest;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Admins configure OIDC issuers once and reuse them; two built-in issuers are always present. */
@MicronautTest(transactional = false)
@Property(name = "credroster.default-org.admins", value = "issuer-admin@example.com")
class IssuersApiTest extends ApiTestSupport {

    static final String ADMIN = "issuer-admin@example.com";

    MutableHttpRequest<?> del(String path) {
        return HttpRequest.DELETE(path).header(TestAuthenticationFetcher.HEADER, ADMIN)
                .header("X-Requested-With", "credroster");
    }

    private Map<String, Object> find(List<Map<String, Object>> rows, String name) {
        return rows.stream().filter(r -> name.equals(r.get("name"))).findFirst().orElseThrow();
    }

    @Test
    void theTwoBuiltInIssuersAreAlwaysListedAndReadOnly() {
        List<Map<String, Object>> rows = jsonList(get("/api/admin/issuers", ADMIN, null));
        Map<String, Object> github = find(rows, "GitHub Actions");
        assertEquals("https://token.actions.githubusercontent.com", github.get("url"));
        assertEquals(true, github.get("builtIn"));
        assertEquals("https://gitlab.com", find(rows, "GitLab CI (gitlab.com)").get("url"));
    }

    @Test
    void aGiteaIssuerDerivesItsOidcUrlFromTheInstanceAddress() {
        String name = unique("gitea-");
        Map<String, Object> created = json(post("/api/admin/issuers",
                Map.of("name", name, "family", "gitea", "baseUrl", "https://gitea.example.com/"), ADMIN, null));
        assertEquals("https://gitea.example.com/api/actions/oidc", created.get("url"));
        assertEquals(false, created.get("builtIn"));
        assertTrue(jsonList(get("/api/admin/issuers", ADMIN, null)).stream().anyMatch(r -> name.equals(r.get("name"))));
    }

    @Test
    void aForgejoIssuerUsesTheApiActionsPathWithoutOidc() {
        Map<String, Object> created = json(post("/api/admin/issuers",
                Map.of("name", unique("forgejo-"), "family", "forgejo", "baseUrl", "https://forge.example.com"),
                ADMIN, null));
        assertEquals("https://forge.example.com/api/actions", created.get("url"));
    }

    @Test
    void aGitHubEnterpriseIssuerDerivesItsServicesTokenUrlFromTheHost() {
        Map<String, Object> created = json(post("/api/admin/issuers",
                Map.of("name", unique("ghe-"), "family", "github-enterprise", "baseUrl", "https://github.example.com"),
                ADMIN, null));
        assertEquals("https://github.example.com/_services/token", created.get("url"));
    }

    @Test
    void aKubernetesIssuerIsTheClusterAddressItself() {
        Map<String, Object> created = json(post("/api/admin/issuers",
                Map.of("name", unique("k8s-"), "family", "kubernetes", "baseUrl", "https://oidc.example.com/cluster"),
                ADMIN, null));
        assertEquals("https://oidc.example.com/cluster", created.get("url"));
    }

    @Test
    void aCustomIssuerNeedsAnInstanceAddressAndAUniqueUnreservedName() {
        // No address for a family that needs one.
        assertThrows(HttpClientResponseException.class, () -> json(post("/api/admin/issuers",
                Map.of("name", unique("x-"), "family", "gitea"), ADMIN, null)));
        // The built-in names are reserved.
        assertThrows(HttpClientResponseException.class, () -> json(post("/api/admin/issuers",
                Map.of("name", "GitHub Actions", "family", "github"), ADMIN, null)));
        // A duplicate name.
        String name = unique("dup-");
        json(post("/api/admin/issuers", Map.of("name", name, "family", "generic", "baseUrl", "https://kc.example.com"),
                ADMIN, null));
        assertThrows(HttpClientResponseException.class, () -> json(post("/api/admin/issuers",
                Map.of("name", name, "family", "generic", "baseUrl", "https://kc.example.com"), ADMIN, null)));
    }

    @Test
    void aCustomIssuerCanBeDeletedButReturns404WhenGone() {
        String name = unique("temp-");
        String id = (String) json(post("/api/admin/issuers",
                Map.of("name", name, "family", "generic", "baseUrl", "https://kc.example.com"), ADMIN, null)).get("id");
        assertEquals(HttpStatus.NO_CONTENT, status(del("/api/admin/issuers/" + id)));
        assertFalse(jsonList(get("/api/admin/issuers", ADMIN, null)).stream().anyMatch(r -> name.equals(r.get("name"))));
        assertEquals(HttpStatus.NOT_FOUND, status(del("/api/admin/issuers/" + id)));
    }
}
