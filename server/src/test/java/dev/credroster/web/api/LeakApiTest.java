package dev.credroster.web.api;

import dev.credroster.credential.Credential;
import dev.credroster.credential.CredentialRepository;
import dev.credroster.job.JobRunner;
import dev.credroster.support.ApiTestSupport;
import dev.credroster.support.FakeSource;
import dev.credroster.support.MutableClock;
import io.micronaut.context.annotation.Property;
import io.micronaut.http.HttpStatus;
import io.micronaut.test.extensions.junit5.annotation.MicronautTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A leaked value is traced to its credential or exchange token, without being stored. */
@MicronautTest(transactional = false)
@Property(name = "credroster.default-org.admins", value = "leak-admin@example.com")
class LeakApiTest extends ApiTestSupport {

    static final String ADMIN = "leak-admin@example.com";
    static FakeSource service;

    @Inject JobRunner jobs;
    @Inject CredentialRepository credentialRows;
    @Inject MutableClock clock;

    @BeforeAll
    static void start() throws Exception {
        service = new FakeSource();
        service.accept("leaked-key-1");
        service.accept("older-key-1");
    }

    @AfterAll
    static void stop() {
        service.close();
    }

    void setUp() {
        json(put("/api/admin/settings/secret-store", Map.of("mode", "MEMORY"), ADMIN, null));
        json(put("/api/admin/sources/apikey", Map.of("settings", Map.of("probeUrl", service.probeUrl())), ADMIN,
                null));
    }

    String spec(String name) {
        return (String) json(post("/api/specs", Map.of("name", name, "source", "apikey", "scopes", List.of(),
                "allowUnverified", true), ADMIN, null)).get("id");
    }

    Map<String, Object> leak(String value) {
        return json(post("/api/admin/leaks", Map.of("value", value), ADMIN, null));
    }

    @SuppressWarnings("unchecked")
    static List<Map<String, Object>> credentials(Map<String, Object> report) {
        return (List<Map<String, Object>>) report.get("credentials");
    }

    @Test
    void findsTheCredentialItsOwnerAndWhoReadsItAndStillKnowsItAfterRevocation() {
        setUp();
        String alice = unique("alice") + "@example.com";
        String spec = spec(unique("Leaky "));
        String id = (String) json(post("/api/credentials", Map.of("specId", spec, "value", "leaked-key-1"), alice,
                null)).get("id");
        jobs.runDue();
        json(post("/api/tokens", Map.of("application", "ci", "specIds", List.of(spec), "hours", 1), alice, null));

        Map<String, Object> report = leak("  leaked-key-1\n");
        List<Map<String, Object>> found = credentials(report);
        assertEquals(1, found.size());
        Map<String, Object> match = found.get(0);
        assertEquals(id, match.get("credentialId"));
        assertEquals(alice, match.get("ownerEmail"));
        assertEquals("ACTIVE", match.get("state"));
        assertEquals(true, match.get("revocable"));
        assertEquals("ci", ((Map<?, ?>) ((List<?>) match.get("dependents")).get(0)).get("application"));
        assertNull(report.get("token"));

        assertTrue(credentials(leak("not-a-known-value")).isEmpty());

        // Revoked: the value is gone from Credroster, but the leaked value is still recognised.
        json(post("/api/credentials/" + id + "/revoke", Map.of(), ADMIN, null));
        Map<String, Object> after = credentials(leak("leaked-key-1")).get(0);
        assertEquals("REVOKED", after.get("state"));
        assertEquals(false, after.get("revocable"));

        // The value itself is never written to the audit log.
        List<Map<String, Object>> audit = auditEntries(get("/api/admin/audit?limit=500", ADMIN, null));
        assertTrue(audit.stream().anyMatch(e -> "LEAK_CHECKED".equals(e.get("action"))));
        assertFalse(audit.toString().contains("leaked-key-1"));
    }

    @Test
    void recognisesAnExchangeToken() {
        setUp();
        String bob = unique("bob") + "@example.com";
        String spec = spec(unique("Token spec "));
        Map<String, Object> created = json(post("/api/tokens", Map.of("application", "deploy", "specIds",
                List.of(spec), "hours", 1), bob, null));
        Map<String, Object> token = (Map<String, Object>) leak((String) created.get("value")).get("token");
        assertNotNull(token);
        assertEquals("deploy", token.get("application"));
        assertEquals("ACTIVE", token.get("status"));
    }

    @Test
    void valuesAddedBeforeFingerprintsGetOneOnTheirNextCheck() {
        setUp();
        String carol = unique("carol") + "@example.com";
        String spec = spec(unique("Older "));
        UUID id = UUID.fromString((String) json(post("/api/credentials", Map.of("specId", spec, "value",
                "older-key-1"), carol, null)).get("id"));
        jobs.runDue();
        Credential c = credentialRows.findById(id).orElseThrow();
        credentialRows.update(new Credential(c.id(), c.organizationId(), c.userId(), c.specId(), c.valueReference(),
                c.state(), c.stateReason(), c.verification(), c.sourceSubject(), c.expiry(), c.lastValidatedAt(),
                c.sourceRevocation(), c.createdAt(), c.updatedAt(), null, c.destination(), c.sourceAccountName()));
        assertTrue(credentials(leak("older-key-1")).isEmpty());

        clock.advance(Duration.ofHours(7));
        jobs.runDue();
        assertEquals(1, credentials(leak("older-key-1")).size());
    }

    @Test
    void adminsOnly() {
        String member = unique("m") + "@example.com";
        assertEquals(HttpStatus.FORBIDDEN, status(post("/api/admin/leaks", Map.of("value", "x"), member, null)));
        assertEquals(HttpStatus.BAD_REQUEST, status(post("/api/admin/leaks", Map.of("value", " "), ADMIN, null)));
    }
}
