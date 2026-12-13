package dev.credroster.web.api;

import dev.credroster.support.ApiTestSupport;
import io.micronaut.context.annotation.Property;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import io.micronaut.test.extensions.junit5.annotation.MicronautTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Admins edit and delete credential specs in the default organization. */
@MicronautTest(transactional = false)
@Property(name = "credroster.default-org.admins", value = "spec-admin@example.com")
class SpecEditingTest extends ApiTestSupport {

    static final String ADMIN = "spec-admin@example.com";

    @BeforeEach
    void source() {
        json(put("/api/admin/sources/apikey", Map.of("settings", Map.of("probeUrl", "http://127.0.0.1:9/probe")),
                ADMIN, null));
    }

    Map<String, Object> spec(String name) {
        return json(post("/api/specs", Map.of("name", name, "source", "apikey", "description", "first",
                "scopes", List.of(), "allowUnverified", true), ADMIN, null));
    }

    @Test
    void anAdminEditsASpecButNotItsSource() {
        String name = unique("edit-");
        String id = (String) spec(name).get("id");
        Map<String, Object> updated = json(put("/api/specs/" + id, Map.of("name", name + "-renamed",
                "description", "second", "instructions", "Ask the platform team.", "scopes", List.of(),
                "allowUnverified", false, "source", "github"), ADMIN, null));
        assertEquals(name + "-renamed", updated.get("name"));
        assertEquals("second", updated.get("description"));
        assertEquals(true, updated.get("allowUnverified"), "API keys can only be attested, so this stays on");
        assertEquals("apikey", updated.get("source"), "the source cannot change");
        assertTrue(jsonList(get("/api/specs", ADMIN, null)).stream().anyMatch(s -> id.equals(s.get("id"))
                && "second".equals(s.get("description"))));
    }

    @Test
    void namesStayUnique() {
        String taken = (String) spec(unique("taken-")).get("name");
        String id = (String) spec(unique("other-")).get("id");
        assertEquals(HttpStatus.CONFLICT, status(put("/api/specs/" + id, Map.of("name", taken, "scopes", List.of(),
                "allowUnverified", true), ADMIN, null)));
        assertEquals(HttpStatus.BAD_REQUEST, status(put("/api/specs/" + id, Map.of("name", " ", "scopes", List.of(),
                "allowUnverified", true), ADMIN, null)));
    }

    @Test
    void membersCannotEditOrDelete() {
        String id = (String) spec(unique("guarded-")).get("id");
        String member = unique("member") + "@example.com";
        assertEquals(HttpStatus.FORBIDDEN, status(put("/api/specs/" + id, Map.of("name", "x", "scopes", List.of(),
                "allowUnverified", true), member, null)));
        assertEquals(HttpStatus.FORBIDDEN, status(delete("/api/specs/" + id, member)));
    }

    @Test
    void anUnusedSpecIsDeletedAndOneInUseIsNot() {
        String unused = (String) spec(unique("unused-")).get("id");
        assertEquals(HttpStatus.NO_CONTENT, status(delete("/api/specs/" + unused, ADMIN)));
        assertTrue(jsonList(get("/api/specs", ADMIN, null)).stream().noneMatch(s -> unused.equals(s.get("id"))));
        assertEquals(HttpStatus.NOT_FOUND, status(delete("/api/specs/" + unused, ADMIN)));

        String used = (String) spec(unique("used-")).get("id");
        json(post("/api/tokens", Map.of("application", "ci", "specIds", List.of(used), "hours", 1), ADMIN, null));
        HttpResponse<String> refused = raw(delete("/api/specs/" + used, ADMIN));
        assertEquals(HttpStatus.CONFLICT, refused.getStatus());
        assertTrue(refused.body().contains("1 exchange token"), refused.body());
    }

    private io.micronaut.http.MutableHttpRequest<?> delete(String path, String user) {
        return HttpRequest.DELETE(path).header(dev.credroster.support.TestAuthenticationFetcher.HEADER, user)
                .header("X-Requested-With", "credroster");
    }
}
