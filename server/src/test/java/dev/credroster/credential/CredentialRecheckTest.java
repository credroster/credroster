package dev.credroster.credential;

import dev.credroster.audit.AuditEntry;
import dev.credroster.audit.AuditService;
import dev.credroster.common.CredrosterException;
import dev.credroster.job.JobRepository;
import dev.credroster.job.JobRunner;
import dev.credroster.job.JobStatus;
import dev.credroster.org.Organization;
import dev.credroster.org.OrganizationService;
import dev.credroster.org.Principal;
import dev.credroster.secretstore.SecretValue;
import dev.credroster.settings.OrganizationSettingsService;
import dev.credroster.source.SourceConfigService;
import dev.credroster.spec.CredentialSpec;
import dev.credroster.spec.CredentialSpecService;
import dev.credroster.support.FakeGitHub;
import dev.credroster.support.MutableClock;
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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Credentials are checked again at once when their spec's rules change, and by hand when someone asks (after fixing
 * the scopes at the source), without starting a second chain of scheduled checks.
 */
@MicronautTest(transactional = false)
class CredentialRecheckTest {

    static FakeGitHub github;

    @Inject OrganizationService orgs;
    @Inject OrganizationSettingsService settings;
    @Inject SourceConfigService sourceConfig;
    @Inject CredentialSpecService specs;
    @Inject CredentialService credentials;
    @Inject JobRunner jobs;
    @Inject JobRepository jobRows;
    @Inject AuditService audit;
    @Inject MutableClock clock;

    Principal admin;
    Principal alice;
    Principal bob;
    CredentialSpec spec;
    String token;

    @BeforeAll
    static void startGitHub() throws Exception {
        github = new FakeGitHub();
    }

    @AfterAll
    static void stopGitHub() {
        github.close();
    }

    @BeforeEach
    void fixture() {
        Organization org = orgs.create("Recheck org", "r" + UUID.randomUUID().toString().substring(0, 8), null,
                "credroster-admin");
        admin = new Principal(org, orgs.findOrProvisionPerson(org, "admin@example.com", "Admin"), true);
        settings.saveSecretStore(admin, new OrganizationSettingsService.SecretStoreInput(
                OrganizationSettingsService.StoreMode.MEMORY));
        sourceConfig.save(admin, "github", github.baseUrl(), Map.of());
        spec = specs.create(admin, "packages", "github", null, null, Set.of("read:packages"), false, null);
        alice = new Principal(org, orgs.findOrProvisionPerson(org, "alice@example.com", "Alice"), false);
        bob = new Principal(org, orgs.findOrProvisionPerson(org, "bob@example.com", "Bob"), false);
        token = "ghp_" + UUID.randomUUID().toString().replace("-", "");
    }

    Credential activeCredential(String... scopes) {
        github.token(token, "alice-gh", scopes);
        Credential pending = credentials.submit(alice, null, spec.id(), SecretValue.of(token));
        jobs.runDue();
        Credential active = credentials.get(alice, pending.id());
        assertEquals(CredentialState.ACTIVE, active.state());
        assertEquals(Verification.VERIFIED, active.verification());
        return active;
    }

    long pendingChecks(Credential c) {
        return jobRows.countBySingletonKeyAndStatus(CredentialChecks.key(c.id()), JobStatus.PENDING);
    }

    List<String> actions(UUID subject) {
        return audit.forSubject(admin.org().id(), subject).stream().map(AuditEntry::action).toList();
    }

    @Test
    void changingASpecsScopesChecksItsCredentialsAtOnce() {
        Credential c = activeCredential("read:packages");

        specs.update(admin, spec.id(), spec.name(), null, null, Set.of("read:packages", "read:org"), false);
        assertTrue(credentials.checking(List.of(c.id())).contains(c.id()), "queued for now, not in six hours");
        jobs.runDue();

        Credential degraded = credentials.get(alice, c.id());
        assertEquals(CredentialState.DEGRADED, degraded.state());
        assertTrue(degraded.stateReason().contains("differ from the spec"), degraded.stateReason());
        assertFalse(credentials.checking(List.of(c.id())).contains(c.id()));
        assertEquals(1, pendingChecks(c), "one scheduled check, not two chains");
        assertTrue(audit.byActor(admin.org().id(), admin.user().id()).stream()
                .anyMatch(e -> e.action().equals("SPEC_RECHECK_STARTED") && e.data() != null
                        && e.data().replace(" ", "").contains("\"credentials\":1")));
    }

    @Test
    void editingOnlyTheNameOrDescriptionChecksNothing() {
        Credential c = activeCredential("read:packages");

        specs.update(admin, spec.id(), "packages (read)", "Read packages", null, Set.of("read:packages"), false);

        assertFalse(credentials.checking(List.of(c.id())).contains(c.id()));
        assertTrue(audit.byActor(admin.org().id(), admin.user().id()).stream()
                .noneMatch(e -> e.action().equals("SPEC_RECHECK_STARTED")));
    }

    @Test
    void afterFixingTheScopesAtTheSourceTheOwnerChecksAgainWithoutANewValue() {
        Credential c = activeCredential("read:packages");
        specs.update(admin, spec.id(), spec.name(), null, null, Set.of("read:packages", "read:org"), false);
        jobs.runDue();
        assertEquals(CredentialState.DEGRADED, credentials.get(alice, c.id()).state());

        github.token(token, "alice-gh", "read:packages", "read:org");
        credentials.recheck(alice, c.id());
        assertTrue(credentials.checking(List.of(c.id())).contains(c.id()));
        jobs.runDue();

        Credential fixed = credentials.get(alice, c.id());
        assertEquals(CredentialState.ACTIVE, fixed.state());
        assertEquals(Verification.VERIFIED, fixed.verification());
        assertEquals(1, pendingChecks(c), "the next scheduled check, once");
        List<String> trail = actions(alice.user().id());
        assertTrue(trail.contains("CREDENTIAL_RECHECK_REQUESTED"));
        assertTrue(trail.stream().filter("CREDENTIAL_VALIDATED"::equals).count() >= 3, "added, degraded, fixed");
    }

    @Test
    void checkingAgainBringsTheScheduledCheckForwardInsteadOfAddingOne() {
        Credential c = activeCredential("read:packages");
        assertEquals(1, pendingChecks(c));

        credentials.recheck(alice, c.id());
        credentials.recheck(alice, c.id());
        assertEquals(1, pendingChecks(c));
        jobs.runDue();
        assertEquals(1, pendingChecks(c));

        // Six hours on, exactly one check runs and schedules the next.
        clock.advance(Duration.ofHours(7));
        jobs.runDue();
        assertEquals(1, pendingChecks(c));
    }

    @Test
    void whoMayAskForACheck() {
        Credential c = activeCredential("read:packages");

        CredrosterException other = assertThrows(CredrosterException.class, () -> credentials.recheck(bob, c.id()));
        assertEquals(io.micronaut.http.HttpStatus.NOT_FOUND, other.status(), "another person does not see it at all");
        credentials.recheck(admin, c.id());
        assertTrue(audit.byActor(admin.org().id(), admin.user().id()).stream()
                .anyMatch(e -> e.action().equals("CREDENTIAL_RECHECK_REQUESTED")), "admins may, as they may revoke");
        jobs.runDue();

        credentials.revoke(alice, c.id());
        assertThrows(CredrosterException.class, () -> credentials.recheck(alice, c.id()),
                "a revoked value is no longer in Credroster");
    }
}
