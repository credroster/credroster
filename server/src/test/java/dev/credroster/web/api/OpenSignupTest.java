package dev.credroster.web.api;

import dev.credroster.support.ApiTestSupport;
import io.micronaut.context.annotation.Property;
import io.micronaut.http.HttpStatus;
import io.micronaut.test.extensions.junit5.annotation.MicronautTest;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Finding 2026-12-03/07: without a domain, signing in must not make anyone a member, so an identity provider that lets
 * anyone in (Google, Entra ID's common endpoint) cannot fill the organization with strangers. The people configuration
 * names, and the people admins add, still get in.
 */
@MicronautTest(transactional = false)
@Property(name = "credroster.default-org.open-signup", value = "false")
@Property(name = "credroster.default-org.admins", value = "boss@example.com")
class OpenSignupTest extends ApiTestSupport {

    @Test
    void aStrangerIsRefused() {
        assertEquals(HttpStatus.FORBIDDEN, status(get("/api/context", unique("stranger") + "@anywhere.test", null)));
    }

    @Test
    void bootstrapAdminsAndAdminGroupMembersGetIn() {
        assertEquals(true, json(get("/api/context", "boss@example.com", null)).get("admin"));
        assertEquals(true, json(get("/api/context", unique("lead") + "@example.com|credroster-admins", null)).get("admin"));
    }

    @Test
    void someoneAnAdminAddedGetsIn() {
        String email = unique("added") + "@partner.test";
        assertEquals(HttpStatus.FORBIDDEN, status(get("/api/context", email, null)));
        json(post("/api/admin/users/person", Map.of("email", email, "name", "Added", "admin", false), "boss@example.com", null));
        assertEquals(false, json(get("/api/context", email, null)).get("admin"));
    }

    @Test
    void aNestedGroupNamedLikeTheAdminGroupDoesNotLetAnyoneIn() {
        String email = unique("sub") + "@example.com|/contractors/credroster-admins";
        assertEquals(HttpStatus.FORBIDDEN, status(get("/api/context", email, null)));
    }
}
