package dev.credroster.web.api;

import dev.credroster.org.DefaultOrganization;
import dev.credroster.org.Organization;
import dev.credroster.support.ApiTestSupport;
import io.micronaut.context.ApplicationContext;
import io.micronaut.context.annotation.Property;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.MediaType;
import io.micronaut.http.client.DefaultHttpClientConfiguration;
import io.micronaut.http.client.HttpClient;
import io.micronaut.runtime.server.EmbeddedServer;
import io.micronaut.test.extensions.junit5.annotation.MicronautTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** One organization, which everyone who signs in joins when open sign-up is on (as in tests), and no front door. */
@MicronautTest(transactional = false)
@Property(name = "credroster.default-org.name", value = "Acme Platform")
@Property(name = "credroster.default-org.admins", value = "boss@example.com, Chief@Example.com")
class DefaultOrganizationTest extends ApiTestSupport {

    @Inject DefaultOrganization defaultOrganization;
    @Inject EmbeddedServer server;
    @Inject ApplicationContext context;

    @Test
    void theDefaultOrganizationIsCreatedFromConfiguration() {
        Organization org = defaultOrganization.get();
        assertEquals("default", org.code());
        assertEquals("Acme Platform", org.name());
        assertNull(org.domain());
        assertEquals(java.util.Set.of(), org.adminGroups(), "configured admin groups are not copied into the database");
        assertEquals(java.util.Set.of("credroster-admins"), defaultOrganization.configuredAdminGroups(org));
    }

    @Test
    void anyoneWhoSignsInEntersWithoutAHeader() {
        String email = unique("anyone") + "@anywhere.test";
        Map<String, Object> context = json(get("/api/context", email, null));
        assertEquals("default", context.get("orgCode"));
        assertEquals("Acme Platform", context.get("orgName"));
        assertEquals(false, context.get("admin"));
        assertEquals(HttpStatus.OK, status(get("/api/credentials", email, null)));
        assertEquals(HttpStatus.FORBIDDEN, status(get("/api/admin/users", email, null)));
    }

    @Test
    void adminsComeFromConfigurationOrTheIdentityProviderRole() {
        assertEquals(true, json(get("/api/context", "boss@example.com", null)).get("admin"));
        assertEquals(true, json(get("/api/context", "chief@example.com", null)).get("admin"));
        assertEquals(true, json(get("/api/context", unique("r") + "@example.com|credroster-admins", null)).get("admin"));
        assertEquals(HttpStatus.OK, status(get("/api/admin/users", "boss@example.com", null)));
    }

    @Test
    void deactivatedPeopleAreRefused() {
        String gone = unique("gone") + "@example.com";
        json(get("/api/context", gone, null));
        String id = (String) jsonList(get("/api/admin/users", "boss@example.com", null)).stream()
                .filter(u -> gone.equals(u.get("email"))).findFirst().orElseThrow().get("id");
        json(post("/api/admin/users/" + id + "/status", Map.of("status", "DEACTIVATED"), "boss@example.com", null));
        assertEquals(HttpStatus.FORBIDDEN, status(get("/api/context", gone, null)));
    }

    @Test
    void organizationsCannotBeCreated() {
        String email = unique("door") + "@example.com";
        assertNotEquals(HttpStatus.OK, status(post("/api/organizations", Map.of("name", "X", "code", unique("x")),
                email, null)));
    }

    @Test
    void signInGoesStraightToTheIdentityProvider() {
        DefaultHttpClientConfiguration config = new DefaultHttpClientConfiguration();
        config.setFollowRedirects(false);
        try (HttpClient noRedirects = HttpClient.create(server.getURL(), config)) {
            HttpResponse<String> response = noRedirects.toBlocking().exchange(
                    HttpRequest.GET("/login/start").accept(MediaType.TEXT_HTML), String.class);
            assertEquals(HttpStatus.SEE_OTHER, response.getStatus());
            assertEquals("/oauth/login/oidc", response.header("Location"));
        }
    }

    @Test
    void theSecretStoreAndTokensAreEditable() {
        assertEquals(HttpStatus.OK, status(put("/api/admin/settings/secret-store", Map.of("mode", "MANAGED"),
                "boss@example.com", null)));
        assertEquals(HttpStatus.OK, status(put("/api/admin/settings/tokens", Map.of("maxHours", 48, "defaultHours", 8),
                "boss@example.com", null)));
    }

    @Test
    void adminsEditTheNameDomainAndContact() {
        String member = unique("m") + "@example.com";
        assertEquals(HttpStatus.FORBIDDEN, status(put("/api/admin/settings/profile", Map.of("name", "Nope"), member,
                null)));
        try {
            Map<String, Object> saved = json(put("/api/admin/settings/profile", Map.of("name", "Acme Vault",
                    "domain", "@Acme.test", "contactName", "Platform team", "contactEmail", "platform@acme.test"),
                    "boss@example.com", null));
            Map<String, Object> profile = section(saved, "profile");
            assertEquals("Acme Vault", profile.get("name"));
            assertEquals("acme.test", profile.get("domain"));
            Map<String, Object> context = json(get("/api/context", "boss@example.com", null));
            assertEquals("Acme Vault", context.get("orgName"));
            assertEquals("platform@acme.test", context.get("contactEmail"));

            // The domain now limits who joins by signing in; people already in stay in.
            assertEquals(HttpStatus.OK, status(get("/api/context", unique("in") + "@acme.test", null)));
            assertEquals(HttpStatus.FORBIDDEN, status(get("/api/context", unique("out") + "@other.test", null)));
            assertEquals(HttpStatus.FORBIDDEN, status(get("/api/context", unique("x") + "@acme.test.evil.org", null)));

            assertEquals(HttpStatus.BAD_REQUEST, status(put("/api/admin/settings/profile", Map.of("name", " "),
                    "boss@example.com", null)));
            assertEquals(HttpStatus.BAD_REQUEST, status(put("/api/admin/settings/profile", Map.of("name", "A",
                    "contactEmail", "not-an-email"), "boss@example.com", null)));
        } finally {
            json(put("/api/admin/settings/profile", Map.of("name", "Acme Platform"), "boss@example.com", null));
        }
    }

    @Test
    void adminGroupsDecideWhoIsAnAdmin() {
        String platform = unique("p") + "@example.com|platform";
        assertEquals(false, json(get("/api/context", platform, null)).get("admin"));
        try {
            Map<String, Object> saved = json(put("/api/admin/settings/admin-groups",
                    Map.of("groups", java.util.List.of("credroster-admins", " platform ", "")), "boss@example.com", null));
            assertEquals(java.util.List.of("credroster-admins", "platform"), section(saved, "admins").get("groups"));
            assertEquals(true, json(get("/api/context", platform, null)).get("admin"));
            assertEquals(HttpStatus.BAD_REQUEST, status(put("/api/admin/settings/admin-groups",
                    Map.of("groups", java.util.List.of("a,b")), "boss@example.com", null)));
        } finally {
            json(put("/api/admin/settings/admin-groups", Map.of("groups", java.util.List.of()), "boss@example.com",
                    null));
        }
    }

    @Test
    void configuredAdminGroupsCountWhateverSettingsHold() {
        // A fresh installation: the first person to sign in from the configured group is an admin.
        String first = unique("first") + "@example.com|credroster-admins";
        assertEquals(true, json(get("/api/context", first, null)).get("admin"));

        Map<String, Object> saved = json(put("/api/admin/settings/admin-groups",
                Map.of("groups", java.util.List.of("platform")), first, null));
        try {
            Map<String, Object> admins = section(saved, "admins");
            assertEquals(java.util.List.of("platform"), admins.get("groups"));
            assertEquals(java.util.List.of("credroster-admins"), admins.get("configuredGroups"));
            assertEquals(true, json(get("/api/context", first, null)).get("admin"),
                    "Settings cannot take away a configured group");
        } finally {
            json(put("/api/admin/settings/admin-groups", Map.of("groups", java.util.List.of()), "boss@example.com",
                    null));
        }
    }

    @Test
    void adminsAreAddedByEmailAndRemovedButNotByThemselves() {
        String carol = unique("carol") + "@example.com";
        Map<String, Object> saved = json(post("/api/admin/settings/admins", Map.of("email", carol), "boss@example.com",
                null));
        @SuppressWarnings("unchecked")
        java.util.List<Map<String, Object>> people = (java.util.List<Map<String, Object>>) section(saved, "admins")
                .get("people");
        Map<String, Object> entry = people.stream().filter(p -> carol.equals(p.get("email"))).findFirst()
                .orElseThrow();
        assertEquals(false, entry.get("bootstrap"));
        assertTrue(people.stream().anyMatch(p -> "chief@example.com".equals(p.get("email"))
                && Boolean.TRUE.equals(p.get("bootstrap"))), "bootstrap admins are listed before they sign in");
        assertEquals(true, json(get("/api/context", carol, null)).get("admin"), "an admin before first sign-in");

        String id = (String) entry.get("id");
        HttpResponse<String> self = raw(post("/api/admin/settings/admins/" + id + "/remove", Map.of(), carol, null));
        assertEquals(HttpStatus.BAD_REQUEST, self.getStatus());
        assertTrue(self.body().contains("cannot remove yourself"));

        json(post("/api/admin/settings/admins/" + id + "/remove", Map.of(), "boss@example.com", null));
        assertEquals(false, json(get("/api/context", carol, null)).get("admin"));
    }

    @Test
    void bootstrapAdminsStayAdminsWhateverTheSettingsSay() {
        json(get("/api/context", "boss@example.com", null));
        String id = (String) jsonList(get("/api/admin/users", "boss@example.com", null)).stream()
                .filter(u -> "boss@example.com".equals(u.get("email"))).findFirst().orElseThrow().get("id");
        json(post("/api/admin/settings/admins/" + id + "/remove", Map.of(), "chief@example.com", null));
        assertEquals(true, json(get("/api/context", "boss@example.com", null)).get("admin"));
    }
}
