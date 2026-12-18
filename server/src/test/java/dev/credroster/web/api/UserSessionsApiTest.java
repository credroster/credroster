package dev.credroster.web.api;

import dev.credroster.audit.AuditEntry;
import dev.credroster.audit.AuditService;
import dev.credroster.org.Organization;
import dev.credroster.org.OrganizationUser;
import dev.credroster.org.Principal;
import dev.credroster.support.ApiTestSupport;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpStatus;
import io.micronaut.test.extensions.junit5.annotation.MicronautTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** An admin ends a person's browser and CLI sessions without deactivating them. */
@MicronautTest(transactional = false)
class UserSessionsApiTest extends ApiTestSupport {

    static final String ADMIN = "sessions-admin@example.com";
    static final String BOB = "sessions-bob@example.com";
    static final String CAROL = "sessions-carol@example.com";
    // A fixed RFC 7636 verifier and its S256 challenge.
    static final String VERIFIER = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk";
    static final String CHALLENGE = "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM";

    @Inject AuditService audit;

    Organization org;

    @BeforeEach
    void fixture() {
        org = organization(ADMIN);
        Principal admin = new Principal(org, person(ADMIN), true);
        orgs.addPerson(admin, BOB, null, false);
        orgs.addPerson(admin, CAROL, null, false);
    }

    @Test
    void endingAPersonsSessionsStopsTheirCliSession() {
        String token = cliSession(CAROL);
        assertEquals(HttpStatus.OK, status(HttpRequest.GET("/api/v1/credentials").bearerAuth(token)));
        Map<String, Object> ended = json(post("/api/admin/users/" + person(CAROL).id() + "/end-sessions", Map.of(),
                ADMIN, org.code()));
        assertEquals(1, ((Number) ended.get("cliSessions")).intValue());
        assertEquals(HttpStatus.UNAUTHORIZED, status(HttpRequest.GET("/api/v1/credentials").bearerAuth(token)));
        assertTrue(audit.forSubject(org.id(), person(CAROL).id()).stream().map(AuditEntry::action)
                .anyMatch("SESSIONS_ENDED"::equals));
        assertEquals(HttpStatus.FORBIDDEN, status(post("/api/admin/users/" + person(CAROL).id() + "/end-sessions",
                Map.of(), BOB, org.code())), "admins only");
        assertEquals(HttpStatus.BAD_REQUEST, status(post("/api/admin/users/" + person(ADMIN).id() + "/end-sessions",
                Map.of(), ADMIN, org.code())), "not your own");
    }

    @Test
    void theUsersListMarksYourOwnRow() {
        Map<String, Object> me = jsonList(get("/api/admin/users", ADMIN, org.code())).stream()
                .filter(u -> ADMIN.equals(u.get("email"))).findFirst().orElseThrow();
        assertEquals(true, me.get("you"));
        assertTrue(jsonList(get("/api/admin/users", ADMIN, org.code())).stream()
                .filter(u -> BOB.equals(u.get("email"))).allMatch(u -> Boolean.FALSE.equals(u.get("you"))));
    }

    OrganizationUser person(String email) {
        return orgs.findPersonByEmail(org.id(), email).orElseThrow();
    }

    /** {@code credroster login} for this sign-in: approve in the browser, then swap the code for a session. */
    String cliSession(String user) {
        String code = (String) json(post("/api/cli-sessions/authorize", Map.of("challenge", CHALLENGE), user,
                org.code())).get("code");
        return (String) json(HttpRequest.POST("/api/v1/cli/session", Map.of("code", code, "verifier", VERIFIER)))
                .get("token");
    }
}
