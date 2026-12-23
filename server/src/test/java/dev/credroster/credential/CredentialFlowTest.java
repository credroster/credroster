package dev.credroster.credential;

import dev.credroster.audit.AuditEntry;
import dev.credroster.audit.AuditService;
import dev.credroster.common.CredrosterException;
import dev.credroster.exchange.ExchangeTokenService;
import dev.credroster.job.JobRunner;
import dev.credroster.notification.AdminNotice;
import dev.credroster.notification.AdminNoticeRepository;
import dev.credroster.notification.NotificationEvent;
import dev.credroster.org.Organization;
import dev.credroster.org.OrganizationService;
import dev.credroster.org.OrganizationUser;
import dev.credroster.org.Principal;
import dev.credroster.source.SourceConfigService;
import dev.credroster.secretstore.SecretValue;
import dev.credroster.settings.OrganizationSettingsService;
import dev.credroster.spec.CredentialSpec;
import dev.credroster.spec.CredentialSpecService;
import dev.credroster.support.FakeGitHub;
import dev.credroster.support.FakeGitea;
import dev.credroster.support.FakeSource;
import dev.credroster.support.MutableClock;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpStatus;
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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@MicronautTest(transactional = false)
class CredentialFlowTest {

    static FakeSource source;

    @Inject OrganizationService orgs;
    @Inject OrganizationSettingsService settings;
    @Inject CredentialSpecService specs;
    @Inject SourceConfigService sourceConfig;
    @Inject CredentialService credentials;
    @Inject ExchangeTokenService tokens;
    @Inject JobRunner jobs;
    @Inject AuditService audit;
    @Inject MutableClock clock;
    @Inject AdminNoticeRepository notices;
    @Inject @Client("/") HttpClient http;

    Principal admin;
    Principal alice;
    Principal bob;
    CredentialSpec spec;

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
        setUp(true);
    }

    void setUp(boolean allowUnverified) {
        Organization org = orgs.create("Test org", "t" + UUID.randomUUID().toString().substring(0, 8), null,
                "credroster-admin");
        OrganizationUser adminUser = orgs.findOrProvisionPerson(org, "admin@example.com", "Admin");
        admin = new Principal(org, adminUser, true);
        settings.saveSecretStore(admin, new OrganizationSettingsService.SecretStoreInput(OrganizationSettingsService.StoreMode.MEMORY));
        org = settings.saveTokens(admin, Duration.ofDays(7).toHours(), 24);
        admin = new Principal(org, adminUser, true);
        sourceConfig.save(admin, "apikey", null, Map.of("probeUrl", source.probeUrl()));
        spec = specs.create(admin, "deploy-key", "apikey", "Deploy key", null, Set.of(), allowUnverified, null);
        alice = person(org, "alice@example.com");
        bob = person(org, "bob@example.com");
    }

    Principal person(Organization org, String email) {
        return new Principal(org, orgs.findOrProvisionPerson(org, email, email), false);
    }

    Credential submitAndValidate(Principal who, UUID subject, String token) {
        Credential pending = credentials.submit(who, subject, spec.id(), SecretValue.of(token));
        assertEquals(CredentialState.PENDING, pending.state());
        jobs.runDue();
        return credentials.get(who, pending.id());
    }

    @Test
    void validCredentialBecomesActiveAndAttested() {
        source.accept("good-1");
        Credential c = submitAndValidate(alice, null, "good-1");

        assertEquals(CredentialState.ACTIVE, c.state());
        assertEquals(Verification.ATTESTED, c.verification());
        assertEquals("good-1", credentials.reveal(alice, c.id()).reveal());
    }

    @Test
    void aStaticSecretNeedsNoSourceSettingsAndIsActiveAndAttestedWithoutAnyCall() {
        // Not configured, and the spec does not ask to accept unverified credentials: a static source has nothing to
        // verify, so specs for it always accept attested ones.
        CredentialSpec password = specs.create(admin, "db-password", "static", "Database password", null, Set.of(),
                false, null);
        assertTrue(password.allowUnverified());
        Credential pending = credentials.submit(alice, null, password.id(), SecretValue.of("s3cret!"));
        jobs.runDue();
        Credential c = credentials.get(alice, pending.id());

        assertEquals(CredentialState.ACTIVE, c.state());
        assertEquals(Verification.ATTESTED, c.verification());
        assertNull(c.sourceSubject());
        assertEquals("s3cret!", credentials.reveal(alice, c.id()).reveal());
    }

    @Test
    void deadCredentialIsRejectedAndItsValueDiscarded() {
        Credential c = submitAndValidate(alice, null, "never-valid");

        assertEquals(CredentialState.REJECTED, c.state());
        assertNull(c.valueReference());
    }

    @Test
    void unverifiableCredentialIsRejectedWhenSpecDoesNotAllowIt() throws Exception {
        try (FakeGitHub github = new FakeGitHub()) {
            github.fineGrainedToken("github_pat_fine", "alice-gh");
            sourceConfig.save(admin, "github", github.baseUrl(), Map.of());
            CredentialSpec strict = specs.create(admin, "strict", "github", null, null, Set.of(), false, null);
            CredentialSpec lenient = specs.create(admin, "lenient", "github", null, null, Set.of(), true, null);

            Credential refused = credentials.submit(alice, null, strict.id(), SecretValue.of("github_pat_fine"));
            Credential attested = credentials.submit(alice, null, lenient.id(), SecretValue.of("github_pat_fine"));
            jobs.runDue();

            Credential r = credentials.get(alice, refused.id());
            assertEquals(CredentialState.REJECTED, r.state());
            assertTrue(r.stateReason().contains("cannot verify"));
            Credential a = credentials.get(alice, attested.id());
            assertEquals(CredentialState.ACTIVE, a.state());
            assertEquals(Verification.ATTESTED, a.verification());
        }
    }

    @Test
    void specsForSourcesThatCannotReportScopesKeepNoScopesAndAcceptAttestedCredentials() {
        CredentialSpec spec = specs.create(admin, "no scopes here", "apikey", null, null, Set.of("read", "write"),
                false, null);
        assertEquals(Set.of(), spec.scopeSet());
        assertTrue(spec.allowUnverified());
        CredentialSpec updated = specs.update(admin, spec.id(), spec.name(), null, null, Set.of("admin"), false);
        assertEquals(Set.of(), updated.scopeSet());
        assertTrue(updated.allowUnverified());
    }

    @Test
    void aGitHubSpecCannotNameAParentScopeAndOneItIncludes() throws Exception {
        try (FakeGitHub github = new FakeGitHub()) {
            sourceConfig.save(admin, "github", github.baseUrl(), Map.of());
            CredrosterException both = assertThrows(CredrosterException.class, () -> specs.create(admin, "both",
                    "github", null, null, Set.of("repo", "repo:status"), false, null));
            assertTrue(both.getMessage().contains("repo already includes repo:status"), both.getMessage());
            assertEquals(Set.of("repo:status", "read:org"), specs.create(admin, "narrow", "github", null, null,
                    Set.of("repo:status", "read:org"), false, null).scopeSet());
        }
    }

    @Test
    void sourceOutageRetriesWithoutChangingState() {
        source.accept("good-3");
        source.goDown(true);
        try {
            Credential pending = credentials.submit(alice, null, spec.id(), SecretValue.of("good-3"));
            jobs.runDue();
            assertEquals(CredentialState.PENDING, credentials.get(alice, pending.id()).state());

            source.goDown(false);
            clock.advance(Duration.ofMinutes(1));
            jobs.runDue();
            assertEquals(CredentialState.ACTIVE, credentials.get(alice, pending.id()).state());
        } finally {
            source.goDown(false);
        }
    }

    @Test
    void aCredentialThatCannotBeCheckedSaysWhyAndIsTriedAgainSoonNotHoursLater() {
        source.accept("good-5");
        source.goDown(true);
        try {
            Credential pending = credentials.submit(alice, null, spec.id(), SecretValue.of("good-5"));
            jobs.runDue();
            Credential waiting = credentials.get(alice, pending.id());
            assertEquals(CredentialState.PENDING, waiting.state());
            assertTrue(waiting.stateReason().startsWith("not checked yet:"), waiting.stateReason());

            // The quick retries (30 s, 1 min, 2 min) fail too.
            for (int i = 0; i < 3; i++) {
                clock.advance(Duration.ofMinutes(3));
                jobs.runDue();
            }
            assertEquals(CredentialState.PENDING, credentials.get(alice, pending.id()).state());

            // Then it is tried again after 15 minutes, not after the 6-hour re-validation interval.
            source.goDown(false);
            clock.advance(Duration.ofMinutes(16));
            jobs.runDue();
            Credential checked = credentials.get(alice, pending.id());
            assertEquals(CredentialState.ACTIVE, checked.state());
            assertNull(checked.stateReason());
        } finally {
            source.goDown(false);
        }
    }

    String served(Principal who) {
        return credentials.serve(who.org(), who.user().id(), spec.id()).map(c -> c.value().reveal()).orElse(null);
    }

    @Test
    void aNewValueReplacesTheCurrentOneOnceItPasses() {
        source.accept("old-1");
        source.accept("new-1");
        Credential old = submitAndValidate(alice, null, "old-1");
        assertEquals(CredentialState.ACTIVE, old.state());

        Credential added = credentials.submit(alice, null, spec.id(), SecretValue.of("new-1"));
        assertEquals("old-1", served(alice), "the current value is served while the new one is checked");

        jobs.runDue();
        assertEquals(CredentialState.ACTIVE, credentials.get(alice, added.id()).state());
        Credential replaced = credentials.get(alice, old.id());
        assertEquals(CredentialState.REVOKED, replaced.state());
        assertEquals(CredentialValidator.REPLACED, replaced.sourceRevocation());
        assertEquals("replaced by a newer value", replaced.stateReason());
        assertNull(replaced.valueReference(), "the replaced value is deleted");
        assertEquals("new-1", served(alice));
    }

    @Test
    void aNewValueThatFailsLeavesTheCurrentOneInPlace() {
        source.accept("old-2");
        Credential old = submitAndValidate(alice, null, "old-2");
        Credential bad = submitAndValidate(alice, null, "typo");

        assertEquals(CredentialState.REJECTED, bad.state());
        assertEquals(CredentialState.ACTIVE, credentials.get(alice, old.id()).state());
        assertEquals("old-2", served(alice));
    }

    @Test
    void theNewestValueToPassWinsWhateverOrderTheChecksFinishIn() {
        source.accept("first-3");
        source.accept("second-3");
        source.goDown(true);
        Credential first;
        Credential second;
        try {
            first = credentials.submit(alice, null, spec.id(), SecretValue.of("first-3"));
            clock.advance(Duration.ofSeconds(1));
            second = credentials.submit(alice, null, spec.id(), SecretValue.of("second-3"));
            jobs.runDue();
        } finally {
            source.goDown(false);
        }
        clock.advance(Duration.ofMinutes(1));
        jobs.runDue();

        assertEquals(CredentialState.ACTIVE, credentials.get(alice, second.id()).state());
        assertEquals(CredentialState.REVOKED, credentials.get(alice, first.id()).state());
        assertEquals("second-3", served(alice));
    }

    @Test
    void replacingAValueLeavesOtherPeopleAndSpecsAlone() {
        source.accept("alice-4");
        source.accept("alice-4b");
        source.accept("bob-4");
        CredentialSpec other = specs.create(admin, "other-key", "apikey", null, null, Set.of(), true, null);
        Credential bobs = submitAndValidate(bob, null, "bob-4");
        Credential alicesOther = credentials.submit(alice, null, other.id(), SecretValue.of("alice-4"));
        jobs.runDue();
        submitAndValidate(alice, null, "alice-4b");

        assertEquals(CredentialState.ACTIVE, credentials.get(bob, bobs.id()).state());
        assertEquals(CredentialState.ACTIVE, credentials.get(alice, alicesOther.id()).state());
    }

    @Test
    void allOfAPersonsCredentialsForASourceBelongToOneAccountButANewValueMayMoveItsOwnSpec() throws Exception {
        try (FakeGitHub github = new FakeGitHub()) {
            github.token("ghp_mine", "alice-gh");
            github.token("ghp_colleague", "carol-gh");
            github.token("ghp_mine_new_account", "alice-new");
            sourceConfig.save(admin, "github", github.baseUrl(), Map.of());
            CredentialSpec packages = specs.create(admin, "packages", "github", null, null, Set.of(), false, null);
            CredentialSpec status = specs.create(admin, "status", "github", null, null, Set.of(), false, null);

            Credential mine = credentials.submit(alice, null, packages.id(), SecretValue.of("ghp_mine"));
            jobs.runDue();
            assertEquals(CredentialState.ACTIVE, credentials.get(alice, mine.id()).state());
            assertEquals("alice-gh", credentials.get(alice, mine.id()).sourceSubject());

            // Another spec with a colleague's token is refused.
            Credential colleague = credentials.submit(alice, null, status.id(), SecretValue.of("ghp_colleague"));
            jobs.runDue();
            Credential refused = credentials.get(alice, colleague.id());
            assertEquals(CredentialState.REJECTED, refused.state());
            assertTrue(refused.stateReason().contains("different github account"), refused.stateReason());

            // A new value for the same spec replaces the old one, even from another account.
            clock.advance(Duration.ofSeconds(1));
            Credential moved = credentials.submit(alice, null, packages.id(), SecretValue.of("ghp_mine_new_account"));
            jobs.runDue();
            assertEquals(CredentialState.ACTIVE, credentials.get(alice, moved.id()).state());
            assertEquals(CredentialState.REVOKED, credentials.get(alice, mine.id()).state());
        }
    }

    @Test
    void revokingAGitHubCredentialRevokesItAtGitHubAndTheNextCheckConfirmsIt() throws Exception {
        try (FakeGitHub github = new FakeGitHub()) {
            github.token("ghp_revoke_me", "alice-gh");
            sourceConfig.save(admin, "github", github.baseUrl(), Map.of());
            CredentialSpec gh = specs.create(admin, "gh-revoke", "github", null, null, Set.of(), false, null);
            Credential c = credentials.submit(alice, null, gh.id(), SecretValue.of("ghp_revoke_me"));
            jobs.runDue();
            assertEquals(CredentialState.ACTIVE, credentials.get(alice, c.id()).state());

            Credential revoked = credentials.revoke(alice, c.id());
            assertEquals(CredentialState.REVOKED, revoked.state());
            assertEquals("REQUESTED", revoked.sourceRevocation());
            assertTrue(github.revoked().contains("ghp_revoke_me"));
        }
    }

    @Test
    void replacedValuesAreRevokedAtTheSourceUnlessTheSpecSaysNot() throws Exception {
        try (FakeGitHub github = new FakeGitHub()) {
            github.token("ghp_old", "alice-gh");
            github.token("ghp_new", "alice-gh");
            github.token("ghp_keep_old", "alice-gh");
            github.token("ghp_keep_new", "alice-gh");
            sourceConfig.save(admin, "github", github.baseUrl(), Map.of());
            CredentialSpec revoking = specs.create(admin, "revoking", "github", null, null, Set.of(), false, null);
            CredentialSpec keeping = specs.create(admin, "Keeping", null, "github", null, null, Set.of(), false, null,
                    false);

            Credential old = credentials.submit(alice, null, revoking.id(), SecretValue.of("ghp_old"));
            Credential keptOld = credentials.submit(alice, null, keeping.id(), SecretValue.of("ghp_keep_old"));
            jobs.runDue();
            clock.advance(Duration.ofSeconds(1));
            credentials.submit(alice, null, revoking.id(), SecretValue.of("ghp_new"));
            credentials.submit(alice, null, keeping.id(), SecretValue.of("ghp_keep_new"));
            jobs.runDue();

            Credential replaced = credentials.get(alice, old.id());
            assertEquals(CredentialState.REVOKED, replaced.state());
            assertEquals("replaced by a newer value; revocation requested at the source", replaced.stateReason());
            assertTrue(github.revoked().contains("ghp_old"));

            assertEquals(CredentialState.REVOKED, credentials.get(alice, keptOld.id()).state());
            assertEquals("replaced by a newer value", credentials.get(alice, keptOld.id()).stateReason());
            assertFalse(github.revoked().contains("ghp_keep_old"), "this spec keeps replaced values at GitHub");
            assertFalse(github.revoked().contains("ghp_new"));
        }
    }

    @Test
    void submittingTheSameSecretAgainDoesNotRevokeItAtTheSource() throws Exception {
        try (FakeGitHub github = new FakeGitHub()) {
            github.token("ghp_same", "alice-gh");
            sourceConfig.save(admin, "github", github.baseUrl(), Map.of());
            CredentialSpec spec = specs.create(admin, "same-secret", "github", null, null, Set.of(), false, null);

            Credential first = credentials.submit(alice, null, spec.id(), SecretValue.of("ghp_same"));
            jobs.runDue();
            clock.advance(Duration.ofSeconds(1));
            Credential again = credentials.submit(alice, null, spec.id(), SecretValue.of("ghp_same"));
            jobs.runDue();

            assertEquals(CredentialState.REVOKED, credentials.get(alice, first.id()).state(),
                    "the older row is still retired");
            assertEquals(CredentialState.ACTIVE, credentials.get(alice, again.id()).state());
            assertFalse(github.revoked().contains("ghp_same"), "the token the new credential holds stays alive");
        }
    }

    @Test
    void revalidationRevokesCredentialsTheSourceNoLongerAccepts() {
        source.accept("good-4");
        Credential c = submitAndValidate(alice, null, "good-4");
        assertEquals(CredentialState.ACTIVE, c.state());

        source.reject("good-4");
        clock.advance(Duration.ofHours(7));
        jobs.runDue();

        Credential after = credentials.get(alice, c.id());
        assertEquals(CredentialState.REVOKED, after.state());
        assertEquals("REVOKED_AT_PROVIDER", after.sourceRevocation());
    }

    @Test
    void giteaTokensAreAttestedTheirAccountIsTrackedAndRevokingLeavesGiteaAlone() throws Exception {
        try (FakeGitea gitea = new FakeGitea()) {
            gitea.token("gt-all", 7, "alice-gitea", "all");
            gitea.token("gt-narrow", 7, "alice-gitea", "read:repository");
            gitea.token("gt-other", 9, "bob-gitea", "all");
            sourceConfig.save(admin, "gitea", gitea.baseUrl(), Map.of());
            // Gitea cannot report scopes, so a spec always accepts attested credentials, whatever was asked.
            CredentialSpec first = specs.create(admin, "gitea-first", "gitea", null, null, Set.of(), false, null);
            CredentialSpec second = specs.create(admin, "gitea-second", "gitea", null, null, Set.of(), false, null);
            assertTrue(first.allowUnverified());

            Credential good = credentials.submit(alice, null, first.id(), SecretValue.of("gt-all"));
            jobs.runDue();
            Credential g = credentials.get(alice, good.id());
            assertEquals(CredentialState.ACTIVE, g.state());
            assertEquals(Verification.ATTESTED, g.verification());
            assertEquals("user 7", g.sourceSubject());
            assertEquals("alice-gitea (user 7)", g.sourceAccount(), "the login is shown, the id is matched");

            // A valid token that lacks read:user works, but whose it is cannot be seen.
            Credential narrow = credentials.submit(alice, null, second.id(), SecretValue.of("gt-narrow"));
            jobs.runDue();
            assertEquals(CredentialState.ACTIVE, credentials.get(alice, narrow.id()).state());
            assertNull(credentials.get(alice, narrow.id()).sourceSubject());

            // The same rule as every source: one account per person.
            Credential other = credentials.submit(alice, null, second.id(), SecretValue.of("gt-other"));
            Credential dead = credentials.submit(alice, null, first.id(), SecretValue.of("gt-nope"));
            jobs.runDue();
            Credential o = credentials.get(alice, other.id());
            assertEquals(CredentialState.REJECTED, o.state());
            assertTrue(o.stateReason().contains("different gitea account"), o.stateReason());
            assertEquals(CredentialState.REJECTED, credentials.get(alice, dead.id()).state());
            assertEquals(CredentialState.ACTIVE, credentials.get(alice, good.id()).state(),
                    "a refused value changes nothing");

            // Gitea cannot revoke a token for us: Credroster deletes its copy and says it could not revoke it there.
            Credential revoked = credentials.revoke(alice, good.id());
            assertEquals(CredentialState.REVOKED, revoked.state());
            assertNull(revoked.valueReference());
            assertTrue(gitea.requests().stream().allMatch(r -> r.startsWith("GET /api/v1/user ")), gitea.requests().toString());
            assertTrue(gitea.requests().stream().anyMatch(r -> r.endsWith("token gt-all")));

            // A token deleted in Gitea is noticed at the next check.
            gitea.delete("gt-narrow");
            clock.advance(Duration.ofHours(7));
            jobs.runDue();
            assertEquals(CredentialState.REVOKED, credentials.get(alice, narrow.id()).state());
            assertEquals("REVOKED_AT_PROVIDER", credentials.get(alice, narrow.id()).sourceRevocation());
        }
    }

    @Test
    void aSecondOwnerOfTheSameSourceAccountIsAcceptedAndAdminsAreToldOnce() throws Exception {
        try (FakeGitea gitea = new FakeGitea()) {
            gitea.token("gt-alice", 7, "alice-gitea", "all");
            gitea.token("gt-alice-2", 7, "alice-gitea", "all");
            sourceConfig.save(admin, "gitea", gitea.baseUrl(), Map.of());
            CredentialSpec gs = specs.create(admin, "gitea-shared", "gitea", null, null, Set.of(), false, null);

            credentials.submit(alice, null, gs.id(), SecretValue.of("gt-alice"));
            jobs.runDue();
            assertTrue(sharedNotices().isEmpty(), "one owner is not shared");

            // Bob registers a token from Alice's account: accepted, and the admins hear about it.
            Credential bobs = credentials.submit(bob, null, gs.id(), SecretValue.of("gt-alice-2"));
            jobs.runDue();
            assertEquals(CredentialState.ACTIVE, credentials.get(bob, bobs.id()).state());
            List<AdminNotice> shared = sharedNotices();
            assertEquals(1, shared.size());
            assertEquals("gitea:user 7", shared.get(0).targetId());
            assertTrue(shared.get(0).summary().contains("account alice-gitea (user 7)"), shared.get(0).summary());
            assertTrue(shared.get(0).summary().contains("alice@example.com"), shared.get(0).summary());
            assertTrue(shared.get(0).summary().contains("bob@example.com"), shared.get(0).summary());

            // A third holder does not raise a second notice while the first is open.
            Principal carol = person(admin.org(), "carol@example.com");
            credentials.submit(carol, null, gs.id(), SecretValue.of("gt-alice"));
            jobs.runDue();
            assertEquals(1, sharedNotices().size());
        }
    }

    private List<AdminNotice> sharedNotices() {
        return notices.findByOrganizationIdAndEventAndTargetIdAndResolvedAtIsNull(admin.org().id(),
                NotificationEvent.SHARED_SOURCE_ACCOUNT, "gitea:user 7");
    }

    @Test
    void ownersCredentialsAreHiddenFromOthersIncludingAdmins() {
        source.accept("good-5");
        Credential c = submitAndValidate(alice, null, "good-5");

        assertThrows(CredrosterException.class, () -> credentials.reveal(bob, c.id()));
        assertThrows(CredrosterException.class, () -> credentials.reveal(admin, c.id()));
        assertThrows(CredrosterException.class, () -> credentials.list(admin, alice.user().id()));
        // Both refused reveals are on Alice's record, with who tried.
        List<AuditEntry> refused = refusals();
        assertEquals(2, refused.size(), refused.toString());
        assertTrue(refused.stream().anyMatch(e -> admin.user().id().equals(e.actorId())));
        assertTrue(refused.stream().anyMatch(e -> bob.user().id().equals(e.actorId())));
    }

    @Test
    void anyAdminManagesIdentitiesCredentials() {
        OrganizationUser bot = orgs.createIdentity(admin, "ci-bot");
        Principal otherAdmin = new Principal(admin.org(), orgs.findOrProvisionPerson(admin.org(), "root@example.com",
                "Root"), true);
        source.accept("bot-key");

        Credential c = submitAndValidate(admin, bot.id(), "bot-key");
        assertEquals(bot.id(), c.userId());
        assertEquals(CredentialState.ACTIVE, c.state());
        assertEquals("bot-key", credentials.reveal(otherAdmin, c.id()).reveal());

        assertThrows(CredrosterException.class, () -> credentials.submit(alice, bot.id(), spec.id(),
                SecretValue.of("x")));
        assertThrows(CredrosterException.class, () -> credentials.reveal(alice, c.id()));
    }

    @Test
    void adminsCannotActAsPeople() {
        assertThrows(CredrosterException.class, () -> credentials.submit(admin, alice.user().id(), spec.id(),
                SecretValue.of("x")));
    }

    @Test
    void revokeStopsServingAndDeletesTheValue() {
        source.accept("good-6");
        Credential c = submitAndValidate(alice, null, "good-6");

        Credential revoked = credentials.revoke(admin, c.id());

        assertEquals(CredentialState.REVOKED, revoked.state());
        assertNull(revoked.valueReference());
        assertEquals("UNSUPPORTED", revoked.sourceRevocation());
        assertThrows(CredrosterException.class, () -> credentials.reveal(alice, c.id()));
    }

    @Test
    void aSpecWithOnlyDeadCredentialsCannotBeDeletedButCanBeArchived() {
        Credential rejected = submitAndValidate(alice, null, "never-valid");
        assertEquals(CredentialState.REJECTED, rejected.state());
        source.accept("good-archive");
        Credential live = submitAndValidate(alice, null, "good-archive");

        assertThrows(CredrosterException.class, () -> specs.delete(admin, spec.id()));
        assertThrows(CredrosterException.class, () -> specs.archive(admin, spec.id()), "a live credential blocks it");
        assertNull(specs.get(admin.org().id(), spec.id()).archivedAt());

        credentials.revoke(admin, live.id());
        CredentialSpec archived = specs.archive(admin, spec.id());

        assertTrue(archived.isArchived());
        assertTrue(specs.list(admin.org().id()).stream().anyMatch(s -> s.id().equals(spec.id())),
                "it stays in the list, for the history that refers to it");
        assertThrows(CredrosterException.class,
                () -> credentials.submit(alice, null, spec.id(), SecretValue.of("another")));
        assertThrows(CredrosterException.class, () -> tokens.create(alice, null, "ci", Set.of(spec.id()),
                clock.instant().plus(Duration.ofHours(1))));
        assertThrows(CredrosterException.class, () -> specs.create(admin, "deploy-key", "apikey", null, null, Set.of(),
                true, null), "its name stays taken");

        CredentialSpec restored = specs.unarchive(admin, spec.id());
        assertNull(restored.archivedAt());
        assertEquals(CredentialState.PENDING,
                credentials.submit(alice, null, spec.id(), SecretValue.of("again")).state());
    }

    @Test
    void machineApiServesCredentialsToTokenHolders() {
        source.accept("good-7");
        Credential c = submitAndValidate(alice, null, "good-7");
        ExchangeTokenService.Created token = tokens.create(alice, null, "ci", Set.of(spec.id()),
                clock.instant().plus(Duration.ofHours(1)));

        Map<?, ?> body = http.toBlocking().retrieve(HttpRequest.GET("/api/v1/credentials/deploy-key")
                .bearerAuth(token.value()), Map.class);
        assertEquals("good-7", body.get("value"));
        assertEquals(spec.id().toString(), body.get("specId"));

        Object[] list = http.toBlocking().retrieve(HttpRequest.GET("/api/v1/credentials")
                .bearerAuth(token.value()), Object[].class);
        assertEquals(1, list.length);

        boolean audited = audit.forSubject(alice.org().id(), alice.user().id()).stream()
                .map(AuditEntry::action).anyMatch("CREDENTIAL_READ"::equals);
        assertTrue(audited);

        credentials.revoke(alice, c.id());
        assertEquals(HttpStatus.NOT_FOUND, statusOf(HttpRequest.GET("/api/v1/credentials/deploy-key")
                .bearerAuth(token.value())));
    }

    @Test
    void applicationsReadASpecByItsKeyOrIdButNotByItsName() {
        source.accept("good-k");
        CredentialSpec named = specs.create(admin, "GitHub packages (read)", "apikey", null, null, Set.of(), true,
                null);
        assertEquals("github-packages-read", named.key(), "the key is suggested from the name");
        Credential c = credentials.submit(alice, null, named.id(), SecretValue.of("good-k"));
        jobs.runDue();
        assertEquals(CredentialState.ACTIVE, credentials.get(alice, c.id()).state());
        ExchangeTokenService.Created token = tokens.create(alice, null, "ci", Set.of(named.id()),
                clock.instant().plus(Duration.ofHours(1)));

        Map<?, ?> byKey = http.toBlocking().retrieve(HttpRequest.GET("/api/v1/credentials/github-packages-read")
                .bearerAuth(token.value()), Map.class);
        assertEquals("good-k", byKey.get("value"));
        assertEquals("github-packages-read", byKey.get("specKey"));
        assertEquals(HttpStatus.OK, statusOf(HttpRequest.GET("/api/v1/credentials/" + named.id())
                .bearerAuth(token.value())));
        assertEquals(HttpStatus.FORBIDDEN, statusOf(HttpRequest.GET(
                "/api/v1/credentials/GitHub%20packages%20(read)").bearerAuth(token.value())),
                "a name is not a key, and an unknown key answers like an uncovered spec");

        Map<?, ?> listed = http.toBlocking().retrieve(HttpRequest.GET("/api/v1/credentials")
                .bearerAuth(token.value()), Map[].class)[0];
        assertEquals("github-packages-read", listed.get("key"));
    }

    @Test
    void specKeysAreCheckedUniqueAndFixed() {
        CredentialSpec custom = specs.create(admin, "Deploy pipeline", "deploy_pipeline-1", "apikey", null, null,
                Set.of(), true, null);
        assertEquals("deploy_pipeline-1", custom.key());
        for (String bad : new String[]{"Has Caps", "-leading", "trailing-", "sp ace", "a/b"}) {
            assertThrows(CredrosterException.class, () -> specs.create(admin, "Bad " + bad, bad, "apikey", null, null,
                    Set.of(), true, null), bad);
        }
        CredrosterException taken = assertThrows(CredrosterException.class, () -> specs.create(admin, "Another",
                "deploy_pipeline-1", "apikey", null, null, Set.of(), true, null));
        assertTrue(taken.getMessage().contains("already exists"));

        CredentialSpec renamed = specs.update(admin, custom.id(), "Deploy pipeline (new name)", null, null, Set.of(),
                true);
        assertEquals("deploy_pipeline-1", renamed.key(), "renaming a spec keeps its key");
    }

    @Test
    void machineApiRejectsBadOrMissingTokensAndOutOfScopeSpecs() {
        assertEquals(HttpStatus.UNAUTHORIZED, statusOf(HttpRequest.GET("/api/v1/credentials/deploy-key")));
        assertEquals(HttpStatus.UNAUTHORIZED, statusOf(HttpRequest.GET("/api/v1/credentials/deploy-key")
                .bearerAuth("cst_nonsense")));

        CredentialSpec other = specs.create(admin, "other-key", "apikey", null, null, Set.of(), true, null);
        ExchangeTokenService.Created token = tokens.create(alice, null, "ci", Set.of(spec.id()),
                clock.instant().plus(Duration.ofHours(1)));
        assertEquals(HttpStatus.FORBIDDEN, statusOf(HttpRequest.GET("/api/v1/credentials/" + other.id())
                .bearerAuth(token.value())));
        assertEquals(HttpStatus.FORBIDDEN, statusOf(HttpRequest.GET("/api/v1/credentials/other-key")
                .bearerAuth(token.value())));
        // A key or id that names no spec at all looks the same, so a token cannot find out which keys exist.
        assertEquals(HttpStatus.FORBIDDEN, statusOf(HttpRequest.GET("/api/v1/credentials/no-such-spec")
                .bearerAuth(token.value())));
        assertEquals(HttpStatus.FORBIDDEN, statusOf(HttpRequest.GET("/api/v1/credentials/" + UUID.randomUUID())
                .bearerAuth(token.value())));

        // The four refusals by a real token are audited against its owner; the unknown token is not.
        List<AuditEntry> refused = refusals();
        assertEquals(4, refused.size(), refused.toString());
        assertTrue(refused.stream().allMatch(e -> token.token().id().equals(e.exchangeTokenId())));
        assertTrue(refused.stream().anyMatch(e -> e.detail().contains("other-key")), refused.toString());
    }

    private List<AuditEntry> refusals() {
        return audit.forSubject(alice.org().id(), alice.user().id()).stream()
                .filter(e -> "CREDENTIAL_READ_REFUSED".equals(e.action())).toList();
    }

    @Test
    void expiredAndRevokedTokensAreRejected() {
        ExchangeTokenService.Created expiring = tokens.create(alice, null, "short", Set.of(spec.id()),
                clock.instant().plus(Duration.ofMinutes(5)));
        ExchangeTokenService.Created revoked = tokens.create(alice, null, "gone", Set.of(spec.id()),
                clock.instant().plus(Duration.ofHours(1)));
        tokens.revoke(alice, revoked.token().id());

        assertEquals(HttpStatus.UNAUTHORIZED, statusOf(HttpRequest.GET("/api/v1/credentials")
                .bearerAuth(revoked.value())));
        clock.advance(Duration.ofMinutes(6));
        assertEquals(HttpStatus.UNAUTHORIZED, statusOf(HttpRequest.GET("/api/v1/credentials")
                .bearerAuth(expiring.value())));

        List<AuditEntry> refused = refusals();
        assertEquals(2, refused.size(), refused.toString());
        assertTrue(refused.stream().anyMatch(e -> e.detail().equals("gone: the exchange token is revoked")),
                refused.toString());
        assertTrue(refused.stream().anyMatch(e -> e.detail().equals("short: the exchange token has expired")),
                refused.toString());
    }

    @Test
    void tokenExpiryIsCappedByTheOrganizationMaximum() {
        assertThrows(CredrosterException.class, () -> tokens.create(alice, null, "long", Set.of(spec.id()),
                clock.instant().plus(Duration.ofDays(8))));
        assertThrows(CredrosterException.class, () -> tokens.create(alice, null, "past", Set.of(spec.id()),
                clock.instant().minusSeconds(1)));
    }

    @Test
    void loweringTheMaximumLeavesExistingTokensAlone() {
        ExchangeTokenService.Created token = tokens.create(alice, null, "ci", Set.of(spec.id()),
                clock.instant().plus(Duration.ofDays(6)));

        Organization lowered = settings.saveTokens(admin, 1, 1);
        Principal aliceAfter = new Principal(lowered, alice.user(), false);

        assertTrue(tokens.authenticate(token.value()).isPresent());
        assertThrows(CredrosterException.class, () -> tokens.create(aliceAfter, null, "new", Set.of(spec.id()),
                clock.instant().plus(Duration.ofDays(2))));
    }

    @Test
    void deactivatedUsersTokensStopWorking() {
        ExchangeTokenService.Created token = tokens.create(alice, null, "ci", Set.of(spec.id()),
                clock.instant().plus(Duration.ofHours(1)));
        assertTrue(tokens.authenticate(token.value()).isPresent());

        orgs.setStatus(admin, alice.user().id(), dev.credroster.org.UserStatus.DEACTIVATED);

        assertFalse(tokens.authenticate(token.value()).isPresent());
    }

    private HttpStatus statusOf(io.micronaut.http.MutableHttpRequest<?> request) {
        try {
            return http.toBlocking().exchange(request).getStatus();
        } catch (HttpClientResponseException e) {
            return e.getStatus();
        }
    }
}
