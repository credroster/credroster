package dev.credroster.exchange;

import dev.credroster.audit.AuditEntry;
import dev.credroster.audit.AuditService;
import dev.credroster.credential.Credential;
import dev.credroster.credential.CredentialService;
import dev.credroster.credential.CredentialState;
import dev.credroster.job.JobRunner;
import dev.credroster.org.Organization;
import dev.credroster.org.OrganizationService;
import dev.credroster.org.OrganizationUser;
import dev.credroster.org.Principal;
import dev.credroster.secretstore.SecretValue;
import dev.credroster.settings.OrganizationSettingsService;
import dev.credroster.source.SourceConfigService;
import dev.credroster.spec.CredentialSpec;
import dev.credroster.spec.CredentialSpecService;
import dev.credroster.support.FakeSource;
import dev.credroster.support.MutableClock;
import dev.credroster.support.TestAuthenticationFetcher;
import dev.credroster.support.TestOrganizationResolver;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.MutableHttpRequest;
import io.micronaut.http.client.HttpClient;
import io.micronaut.http.client.annotation.Client;
import io.micronaut.http.client.exceptions.HttpClientResponseException;
import io.micronaut.test.extensions.junit5.annotation.MicronautTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Signing the CLI in with the browser: approve, swap the code for a session, read your own credentials, log out. */
@MicronautTest(transactional = false)
class CliSessionTest {

    static FakeSource source;

    @Inject OrganizationService orgs;
    @Inject OrganizationSettingsService settings;
    @Inject CredentialSpecService specs;
    @Inject SourceConfigService sourceConfig;
    @Inject CredentialService credentials;
    @Inject JobRunner jobs;
    @Inject AuditService audit;
    @Inject MutableClock clock;
    @Inject @Client("/") HttpClient http;

    Organization org;
    Principal alice;
    CredentialSpec held;
    CredentialSpec notHeld;

    // A fixed RFC 7636 verifier and its S256 challenge.
    static final String VERIFIER = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk";
    static final String CHALLENGE = "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM";

    @BeforeAll
    static void startSource() throws Exception {
        source = new FakeSource();
    }

    @AfterAll
    static void stopSource() {
        source.close();
    }

    @BeforeEach
    void fixture() {
        org = orgs.create("CLI org", "c" + UUID.randomUUID().toString().substring(0, 8), null, "credroster-admin");
        OrganizationUser adminUser = orgs.findOrProvisionPerson(org, "admin@example.com", "Admin");
        Principal admin = new Principal(org, adminUser, true);
        settings.saveSecretStore(admin, new OrganizationSettingsService.SecretStoreInput(OrganizationSettingsService.StoreMode.MEMORY));
        org = settings.saveTokens(admin, Duration.ofDays(7).toHours(), 24);
        admin = new Principal(org, adminUser, true);
        sourceConfig.save(admin, "apikey", null, Map.of("probeUrl", source.probeUrl()));
        held = specs.create(admin, "deploy-key", "apikey", null, null, Set.of(), true, null);
        notHeld = specs.create(admin, "other-key", "apikey", null, null, Set.of(), true, null);
        alice = new Principal(org, orgs.findOrProvisionPerson(org, "alice@example.com", "Alice"), false);
        source.accept("alice-value");
        Credential c = credentials.submit(alice, null, held.id(), SecretValue.of("alice-value"));
        jobs.runDue();
        assertEquals(CredentialState.ACTIVE, credentials.get(alice, c.id()).state());
    }

    @Test
    void aPersonSignsTheCliInAndReadsTheirOwnCredentials() {
        String code = authorize("alice@example.com", CHALLENGE, "credroster CLI on laptop");
        Map<?, ?> session = exchange(code, VERIFIER);
        String token = (String) session.get("token");
        assertTrue(token.startsWith("css_"));
        assertEquals(org.code(), session.get("organization"));
        assertEquals("alice@example.com", session.get("email"));
        assertNotNull(session.get("expiry"));

        Map<?, ?>[] list = http.toBlocking().retrieve(HttpRequest.GET("/api/v1/credentials").bearerAuth(token),
                Map[].class);
        assertEquals(1, list.length, "only the specs the person holds");
        assertEquals("deploy-key", list[0].get("key"));
        assertEquals(true, list[0].get("available"));

        Map<?, ?> value = http.toBlocking().retrieve(HttpRequest.GET("/api/v1/credentials/deploy-key")
                .bearerAuth(token), Map.class);
        assertEquals("alice-value", value.get("value"));
        assertEquals(HttpStatus.NOT_FOUND, statusOf(HttpRequest.GET("/api/v1/credentials/other-key")
                .bearerAuth(token)), "a spec the person holds nothing for");
        assertEquals(HttpStatus.FORBIDDEN, statusOf(HttpRequest.GET("/api/v1/credentials/no-such-spec")
                .bearerAuth(token)));

        List<String> actions = audit.forSubject(org.id(), alice.user().id()).stream().map(AuditEntry::action)
                .toList();
        assertTrue(actions.contains("CLI_SESSION_CREATED"));
        assertTrue(actions.contains("CREDENTIAL_READ"));

        assertEquals(HttpStatus.NO_CONTENT, statusOf(HttpRequest.DELETE("/api/v1/cli/session").bearerAuth(token)));
        assertEquals(HttpStatus.UNAUTHORIZED, statusOf(HttpRequest.GET("/api/v1/credentials").bearerAuth(token)));
        assertTrue(audit.forSubject(org.id(), alice.user().id()).stream().map(AuditEntry::action)
                .anyMatch("CLI_SESSION_REVOKED"::equals));
    }

    @Test
    void aCodeWorksOnceAndOnlyWithItsVerifier() {
        String code = authorize("alice@example.com", CHALLENGE, null);
        assertEquals(HttpStatus.OK, statusOf(post("/api/v1/cli/session", Map.of("code", code, "verifier", VERIFIER))));
        assertEquals(HttpStatus.BAD_REQUEST,
                statusOf(post("/api/v1/cli/session", Map.of("code", code, "verifier", VERIFIER))), "used");

        String other = authorize("alice@example.com", CHALLENGE, null);
        String wrong = "x".repeat(43);
        assertEquals(HttpStatus.BAD_REQUEST, statusOf(post("/api/v1/cli/session",
                Map.of("code", other, "verifier", wrong))));
        assertEquals(HttpStatus.BAD_REQUEST, statusOf(post("/api/v1/cli/session",
                Map.of("code", other, "verifier", VERIFIER))), "a wrong verifier spends the code");

        String late = authorize("alice@example.com", CHALLENGE, null);
        clock.advance(Duration.ofMinutes(6));
        assertEquals(HttpStatus.BAD_REQUEST, statusOf(post("/api/v1/cli/session",
                Map.of("code", late, "verifier", VERIFIER))), "expired");
    }

    @Test
    void approvingNeedsASignedInPersonAndAChallenge() {
        assertEquals(HttpStatus.UNAUTHORIZED, statusOf(post("/api/cli-sessions/authorize",
                Map.of("challenge", CHALLENGE)).header("X-Requested-With", "credroster")
                .header(TestOrganizationResolver.HEADER, org.code())));
        assertEquals(HttpStatus.BAD_REQUEST, statusOf(asPerson(post("/api/cli-sessions/authorize",
                Map.of("challenge", "short")), "alice@example.com")));
    }

    @Test
    void aSessionEndsAtItsExpiryOrWhenRevokedOnTheWebApp() {
        String token = (String) exchange(authorize("alice@example.com", CHALLENGE, "first"), VERIFIER).get("token");
        String second = (String) exchange(authorize("alice@example.com", CHALLENGE, "second"), VERIFIER)
                .get("token");

        Map<?, ?> listed = http.toBlocking().retrieve(asPerson(HttpRequest.GET("/api/cli-sessions"),
                "alice@example.com"), Map.class);
        List<?> rows = (List<?>) listed.get("sessions");
        assertEquals(2, rows.size());
        assertEquals(12, ((Number) listed.get("hours")).intValue());
        String id = (String) ((Map<?, ?>) rows.stream().filter(r -> "second".equals(((Map<?, ?>) r).get("client")))
                .findFirst().orElseThrow()).get("id");

        // Someone else cannot end it; the owner can.
        orgs.findOrProvisionPerson(org, "bob@example.com", "Bob");
        assertEquals(HttpStatus.NOT_FOUND, statusOf(asPerson(post("/api/cli-sessions/" + id + "/revoke", Map.of()),
                "bob@example.com")));
        assertEquals(HttpStatus.NO_CONTENT, statusOf(asPerson(post("/api/cli-sessions/" + id + "/revoke", Map.of()),
                "alice@example.com")));
        assertEquals(HttpStatus.UNAUTHORIZED, statusOf(HttpRequest.GET("/api/v1/credentials").bearerAuth(second)));

        assertEquals(HttpStatus.OK, statusOf(HttpRequest.GET("/api/v1/credentials").bearerAuth(token)));
        clock.advance(Duration.ofHours(13));
        assertEquals(HttpStatus.UNAUTHORIZED, statusOf(HttpRequest.GET("/api/v1/credentials").bearerAuth(token)));
    }

    private String authorize(String email, String challenge, String client) {
        Map<String, Object> body = new java.util.HashMap<>(Map.of("challenge", challenge));
        if (client != null) {
            body.put("client", client);
        }
        Map<?, ?> answer = http.toBlocking().retrieve(asPerson(post("/api/cli-sessions/authorize", body), email),
                Map.class);
        return (String) answer.get("code");
    }

    private Map<?, ?> exchange(String code, String verifier) {
        return http.toBlocking().retrieve(post("/api/v1/cli/session", Map.of("code", code, "verifier", verifier)),
                Map.class);
    }

    private MutableHttpRequest<?> post(String path, Object body) {
        return HttpRequest.POST(path, body);
    }

    private MutableHttpRequest<?> asPerson(MutableHttpRequest<?> request, String email) {
        return request.header(TestAuthenticationFetcher.HEADER, email).header(TestOrganizationResolver.HEADER, org.code())
                .header("X-Requested-With", "credroster");
    }

    private HttpStatus statusOf(MutableHttpRequest<?> request) {
        try {
            return http.toBlocking().exchange(request).getStatus();
        } catch (HttpClientResponseException e) {
            return e.getStatus();
        }
    }
}
