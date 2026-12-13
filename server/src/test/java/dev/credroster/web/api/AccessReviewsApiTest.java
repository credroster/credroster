package dev.credroster.web.api;

import dev.credroster.credential.Credential;
import dev.credroster.credential.CredentialService;
import dev.credroster.job.JobRunner;
import dev.credroster.org.Organization;
import dev.credroster.org.OrganizationUser;
import dev.credroster.org.Principal;
import dev.credroster.secretstore.SecretValue;
import dev.credroster.settings.OrganizationSettingsService;
import dev.credroster.source.SourceConfigService;
import dev.credroster.spec.CredentialSpec;
import dev.credroster.spec.CredentialSpecService;
import dev.credroster.support.ApiTestSupport;
import dev.credroster.support.FakeSource;
import dev.credroster.support.MutableClock;
import io.micronaut.http.HttpStatus;
import io.micronaut.test.extensions.junit5.annotation.MicronautTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Access reviews through the browser API. */
@MicronautTest(transactional = false)
class AccessReviewsApiTest extends ApiTestSupport {

    static FakeSource source;

    @Inject OrganizationSettingsService settings;
    @Inject SourceConfigService sourceConfig;
    @Inject CredentialSpecService specs;
    @Inject CredentialService credentials;
    @Inject JobRunner jobs;
    @Inject MutableClock clock;

    @BeforeAll
    static void start() throws Exception {
        source = new FakeSource();
    }

    @AfterAll
    static void stop() {
        source.close();
    }

    @Test
    void anAdminStartsAReviewAndTheOwnerAnswersIt() {
        String adminEmail = unique("admin") + "@example.net";
        Organization org = organization(adminEmail);
        OrganizationUser adminUser = orgs.findPersonByEmail(org.id(), adminEmail).orElseThrow();
        Principal admin = new Principal(org, adminUser, true);
        settings.saveSecretStore(admin, new OrganizationSettingsService.SecretStoreInput(OrganizationSettingsService.StoreMode.MEMORY));
        sourceConfig.save(admin, "apikey", null, Map.of("probeUrl", source.probeUrl()));
        CredentialSpec spec = specs.create(admin, "Deploy key", "apikey", null, null, Set.of(), true, null);
        String aliceEmail = unique("alice") + "@example.net";
        Principal alice = new Principal(org, orgs.findOrProvisionPerson(org, aliceEmail, "Alice"), false);
        String token = unique("tok");
        source.accept(token);
        Credential c = credentials.submit(alice, null, spec.id(), SecretValue.of(token));
        while (jobs.runDue() > 0) {
            // validate it
        }

        assertEquals(HttpStatus.FORBIDDEN, status(get("/api/admin/access-reviews", aliceEmail, org.code())));
        Map<String, Object> preview = json(get("/api/admin/access-reviews/preview?scope=ALL", adminEmail,
                org.code()));
        assertEquals(1, ((Number) preview.get("credentials")).intValue());

        Map<String, Object> started = json(post("/api/admin/access-reviews", Map.of("name", "Q4",
                "scope", "ALL", "deadline", clock.instant().plus(Duration.ofDays(7)).toString(),
                "deadlineAction", "FLAG"), adminEmail, org.code()));
        @SuppressWarnings("unchecked")
        Map<String, Object> review = (Map<String, Object>) started.get("review");
        assertEquals("OPEN", review.get("status"));
        assertEquals(1, ((Number) review.get("items")).intValue());

        List<Map<String, Object>> mine = jsonList(get("/api/access-reviews/mine", aliceEmail, org.code()));
        assertEquals(1, mine.size());
        @SuppressWarnings("unchecked")
        Map<String, Object> item = (Map<String, Object>) mine.getFirst().get("item");
        @SuppressWarnings("unchecked")
        Map<String, Object> snapshot = (Map<String, Object>) item.get("snapshot");
        assertEquals("Deploy key", snapshot.get("specName"));

        var bad = raw(post("/api/access-reviews/items/" + item.get("id") + "/decision", Map.of("decision", "MAYBE"),
                aliceEmail, org.code()));
        assertEquals(HttpStatus.BAD_REQUEST, bad.getStatus());

        // Nobody answers; the admin closes it and the credential shows as flagged.
        Map<String, Object> closed = json(post("/api/admin/access-reviews/" + review.get("id") + "/close", Map.of(),
                adminEmail, org.code()));
        @SuppressWarnings("unchecked")
        Map<String, Object> summary = (Map<String, Object>) closed.get("summary");
        assertTrue(summary.get("counts").toString().contains("FLAGGED=1"), summary.toString());
        List<Map<String, Object>> held = jsonList(get("/api/credentials", aliceEmail, org.code()));
        assertEquals("Q4", held.stream().filter(m -> m.get("id").equals(c.id().toString())).findFirst()
                .orElseThrow().get("flaggedIn"));
        assertTrue(jsonList(get("/api/access-reviews/mine", aliceEmail, org.code())).isEmpty());
    }
}
