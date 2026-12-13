package dev.credroster.web.api;

import dev.credroster.credential.DestinationPins;
import dev.credroster.job.JobRunner;
import dev.credroster.support.ApiTestSupport;
import dev.credroster.support.FakeSource;
import dev.credroster.support.MutableClock;
import io.micronaut.context.annotation.Property;
import io.micronaut.test.extensions.junit5.annotation.MicronautTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Finding 2026-12-03/02: an admin (or an admin API key) who points a source at their own server must not receive
 * people's credential values. Each value is pinned to the address it was added under; after a change Credroster holds it
 * back until its owner confirms.
 */
@MicronautTest(transactional = false)
@Property(name = "credroster.default-org.admins", value = "pin-admin@example.com")
class SourceDestinationPinTest extends ApiTestSupport {

    static final String ADMIN = "pin-admin@example.com";
    static FakeSource real;
    static FakeSource attacker;

    @Inject JobRunner jobs;
    @Inject MutableClock clock;

    @BeforeAll
    static void start() throws Exception {
        real = new FakeSource();
        attacker = new FakeSource();
    }

    @AfterAll
    static void stop() {
        real.close();
        attacker.close();
    }

    /** A fresh API key source pointing at the real service, and a spec on it. Returns the spec id and source id. */
    String[] sourceAndSpec() {
        json(put("/api/admin/settings/secret-store", Map.of("mode", "MEMORY"), ADMIN, null));
        String key = unique("svc-").toLowerCase();
        json(post("/api/admin/sources/apikey", Map.of("key", key, "name", "Service " + key), ADMIN, null));
        String source = "apikey:" + key;
        point(source, real);
        String spec = (String) json(post("/api/specs", Map.of("name", unique("Key "), "source", source, "scopes",
                List.of(), "allowUnverified", true), ADMIN, null)).get("id");
        return new String[] {spec, source};
    }

    void point(String source, FakeSource at) {
        json(put("/api/admin/sources/" + source, Map.of("settings", Map.of("probeUrl", at.probeUrl())), ADMIN, null));
    }

    Map<String, Object> credential(String owner, String id) {
        return jsonList(get("/api/credentials", owner, null)).stream().filter(c -> id.equals(c.get("id")))
                .findFirst().orElseThrow();
    }

    Map<String, Object> identityCredential(String identityId, String id) {
        return jsonList(get("/api/credentials?as=" + identityId, ADMIN, null)).stream()
                .filter(c -> id.equals(c.get("id"))).findFirst().orElseThrow();
    }

    void sixHoursLater() {
        clock.advance(Duration.ofHours(7));
        jobs.runDue();
    }

    @Test
    void aPersonsValueIsNotSentToANewAddressUntilTheyConfirm() {
        String[] s = sourceAndSpec();
        String alice = unique("alice") + "@example.com";
        String token = unique("alice-token-");
        real.accept(token);
        String id = (String) json(post("/api/credentials", Map.of("specId", s[0], "value", token), alice, null))
                .get("id");
        jobs.runDue();
        assertEquals("ACTIVE", credential(alice, id).get("state"));

        // The admin points the source at a server they control, revocation included, and the regular check comes round.
        json(put("/api/admin/sources/" + s[1], Map.of("settings", Map.of("probeUrl", attacker.probeUrl(),
                "revokeUrl", attacker.probeUrl())), ADMIN, null));
        sixHoursLater();
        assertFalse(attacker.received().contains(token), "the value must not reach the new address");
        assertTrue(jsonList(get("/api/admin/notices", ADMIN, null)).stream()
                .anyMatch(n -> "SOURCE_ADDRESS_CHANGED".equals(n.get("event"))), "admins are told");
        Map<String, Object> held = credential(alice, id);
        assertEquals("ACTIVE", held.get("state"), "applications still read it");
        assertEquals(DestinationPins.HELD, held.get("reason"));
        assertEquals(true, held.get("destinationHeld"));
        assertTrue(((List<?>) held.get("destinationHosts")).contains(attacker.probeUrl().split("/")[2]));

        // Revoking it does not send it there either.
        json(post("/api/credentials/" + id + "/revoke", Map.of(), ADMIN, null));
        assertFalse(attacker.received().contains(token));
        assertEquals("FAILED", credential(alice, id).get("sourceRevocation"));

        List<Map<String, Object>> audit = auditEntries(get("/api/admin/audit?limit=500", ADMIN, null));
        assertTrue(audit.stream().anyMatch(e -> "PROVIDER_CONFIG_SAVED".equals(e.get("action"))
                && Boolean.TRUE.equals(((Map<?, ?>) e.get("data")).get("destinationChanged"))));
    }

    @Test
    void theOwnerCanConfirmTheNewAddress() {
        String[] s = sourceAndSpec();
        String bob = unique("bob") + "@example.com";
        String token = unique("bob-token-");
        real.accept(token);
        String id = (String) json(post("/api/credentials", Map.of("specId", s[0], "value", token), bob, null))
                .get("id");
        jobs.runDue();
        point(s[1], attacker); // say the service really moved
        attacker.accept(token);
        sixHoursLater();
        assertFalse(attacker.received().contains(token));

        // Someone else cannot confirm for Bob, not even an admin.
        assertEquals(io.micronaut.http.HttpStatus.NOT_FOUND,
                status(post("/api/credentials/" + id + "/confirm-destination", Map.of(), ADMIN, null)));

        Map<String, Object> confirmed = json(post("/api/credentials/" + id + "/confirm-destination", Map.of(), bob,
                null));
        assertEquals(false, confirmed.get("destinationHeld"));
        jobs.runDue();
        assertTrue(attacker.received().contains(token), "after confirming, Credroster checks it at the new address");
        Map<String, Object> after = credential(bob, id);
        assertEquals("ACTIVE", after.get("state"));
        assertFalse(DestinationPins.HELD.equals(after.get("reason")));
        assertTrue(auditEntries(get("/api/admin/audit?limit=500", ADMIN, null)).stream()
                .anyMatch(e -> "CREDENTIAL_DESTINATION_CONFIRMED".equals(e.get("action"))));
    }

    @Test
    void aValueAddedAfterTheChangeGoesToTheNewAddress() {
        String[] s = sourceAndSpec();
        point(s[1], attacker);
        String carol = unique("carol") + "@example.com";
        String token = unique("carol-token-");
        attacker.accept(token);
        String id = (String) json(post("/api/credentials", Map.of("specId", s[0], "value", token), carol, null))
                .get("id");
        jobs.runDue();
        assertEquals("ACTIVE", credential(carol, id).get("state"), "added under the new address, so it is checked there");
    }

    @Test
    void anIdentitysValueFollowsTheSource() {
        String[] s = sourceAndSpec();
        String identity = (String) json(post("/api/admin/identities", Map.of("name", unique("ci-")), ADMIN, null))
                .get("id");
        String token = unique("ci-token-");
        real.accept(token);
        attacker.accept(token);
        String id = (String) json(post("/api/credentials", Map.of("specId", s[0], "value", token, "as", identity),
                ADMIN, null)).get("id");
        jobs.runDue();
        point(s[1], attacker);
        sixHoursLater();
        // Admins can reveal an identity's value anyway, so there is nothing to protect by holding it back.
        assertTrue(attacker.received().contains(token));
        assertEquals(false, identityCredential(identity, id).get("destinationHeld"));
    }

    @Test
    void renamingASourceIsNotAnAddressChange() {
        String[] s = sourceAndSpec();
        String dana = unique("dana") + "@example.com";
        String token = unique("dana-token-");
        real.accept(token);
        String id = (String) json(post("/api/credentials", Map.of("specId", s[0], "value", token), dana, null))
                .get("id");
        jobs.runDue();
        json(put("/api/admin/sources/" + s[1], Map.of("settings", Map.of("probeUrl", real.probeUrl(), "name",
                "Renamed", "deadStatuses", "401,403,404")), ADMIN, null));
        int before = real.received().size();
        sixHoursLater();
        assertTrue(real.received().size() > before, "still checked");
        assertEquals(false, credential(dana, id).get("destinationHeld"));
    }
}
