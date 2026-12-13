package dev.credroster.review;

import dev.credroster.audit.AuditEntry;
import dev.credroster.audit.AuditService;
import dev.credroster.common.CredrosterException;
import dev.credroster.credential.Credential;
import dev.credroster.credential.CredentialService;
import dev.credroster.credential.CredentialState;
import dev.credroster.exchange.ExchangeTokenService;
import dev.credroster.job.JobRunner;
import dev.credroster.notification.AdminNotice;
import dev.credroster.notification.AdminNoticeRepository;
import dev.credroster.notification.NotificationEvent;
import dev.credroster.notification.NotificationService;
import dev.credroster.notification.SmtpSecurity;
import dev.credroster.offboarding.OffboardingService;
import dev.credroster.org.Organization;
import dev.credroster.org.OrganizationService;
import dev.credroster.org.OrganizationUser;
import dev.credroster.org.Principal;
import dev.credroster.secretstore.SecretValue;
import dev.credroster.settings.OrganizationSettingsService;
import dev.credroster.source.SourceConfigService;
import dev.credroster.spec.CredentialSpec;
import dev.credroster.spec.CredentialSpecService;
import dev.credroster.support.FakeMailSender;
import dev.credroster.support.FakeSource;
import dev.credroster.support.MutableClock;
import io.micronaut.test.extensions.junit5.annotation.MicronautTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@MicronautTest(transactional = false)
class AccessReviewTest {

    static FakeSource source;

    @Inject OrganizationService orgs;
    @Inject OrganizationSettingsService orgSettings;
    @Inject CredentialSpecService specs;
    @Inject SourceConfigService sourceConfig;
    @Inject CredentialService credentials;
    @Inject ExchangeTokenService tokens;
    @Inject OffboardingService offboardings;
    @Inject AccessReviewService reviews;
    @Inject AccessReviewReminderHandler reminders;
    @Inject NotificationService notificationSettings;
    @Inject AdminNoticeRepository notices;
    @Inject AuditService audit;
    @Inject JobRunner jobs;
    @Inject FakeMailSender mail;
    @Inject MutableClock clock;

    Organization org;
    Principal admin;
    Principal alice;
    Principal bob;
    OrganizationUser identity;
    CredentialSpec deployKey;
    CredentialSpec registry;
    String code;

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
        code = "r" + UUID.randomUUID().toString().substring(0, 8);
        org = orgs.create("Review org", code, null, "credroster-admin");
        OrganizationUser adminUser = orgs.findOrProvisionPerson(org, "admin-" + code + "@example.com", "Admin");
        admin = new Principal(org, adminUser, true);
        orgSettings.saveSecretStore(admin, new OrganizationSettingsService.SecretStoreInput(OrganizationSettingsService.StoreMode.MEMORY));
        org = orgSettings.saveTokens(admin, Duration.ofDays(30).toHours(), 24);
        admin = new Principal(org, adminUser, true);
        sourceConfig.save(admin, "apikey", null, Map.of("probeUrl", source.probeUrl()));
        deployKey = specs.create(admin, "Deploy key", "apikey", "Deploy key", null, Set.of(), true, null);
        registry = specs.create(admin, "Registry", "apikey", "Registry", null, Set.of(), true, null);
        alice = new Principal(org, orgs.findOrProvisionPerson(org, email("alice"), "Alice"), false);
        bob = new Principal(org, orgs.findOrProvisionPerson(org, email("bob"), "Bob"), false);
        identity = orgs.createIdentity(admin, "deployer-" + code);
        notificationSettings.save(admin, new NotificationService.SettingsInput(true, "localhost", 2525,
                SmtpSecurity.NONE, null, null, "credroster@example.com", null));
    }

    String email(String who) {
        return who + "-" + code + "@example.com";
    }

    void drain() {
        while (jobs.runDue() > 0) {
            // keep going
        }
    }

    Credential active(Principal who, UUID subject, CredentialSpec spec, String token) {
        source.accept(token);
        Credential c = credentials.submit(who, subject, spec.id(), SecretValue.of(token));
        drain();
        Credential checked = credentials.get(who.admin() ? admin : who, c.id());
        assertEquals(CredentialState.ACTIVE, checked.state());
        return checked;
    }

    AccessReviewService.Detail start(AccessReview.DeadlineAction action) {
        return reviews.start(admin, new AccessReviewService.StartInput("Q4 review", AccessReview.Scope.ALL, null,
                clock.instant().plus(Duration.ofDays(14)), action));
    }

    AccessReviewItem item(AccessReviewService.Detail review, Principal owner, CredentialSpec spec) {
        return review.items().stream().filter(i -> i.ownerId().equals(owner.user().id()) && i.specId().equals(spec.id()))
                .findFirst().orElseThrow();
    }

    AccessReviewItem reload(AccessReviewService.Detail review, AccessReviewItem item) {
        return reviews.get(admin, review.review().id()).items().stream().filter(i -> i.id().equals(item.id()))
                .findFirst().orElseThrow();
    }

    List<AdminNotice> openNotices() {
        return notices.findByOrganizationIdAndResolvedAtIsNullOrderByCreatedAtDesc(org.id());
    }

    // ---- starting ----

    @Test
    void aReviewCoversCurrentCredentialsOfActiveOwnersWithASnapshot() {
        Credential a = active(alice, null, deployKey, "a-" + code);
        tokens.create(alice, alice.user().id(), "ci-" + code, Set.of(deployKey.id()),
                clock.instant().plus(Duration.ofDays(7)));
        active(bob, null, registry, "b-" + code);
        active(admin, identity.id(), deployKey, "i-" + code);
        credentials.submit(alice, null, registry.id(), SecretValue.of("pending-" + code));
        source.goDown(true);
        try {
            drain(); // the registry value stays pending: the source is down
        } finally {
            source.goDown(false);
        }
        OrganizationUser carol = orgs.findOrProvisionPerson(org, email("carol"), "Carol");
        active(new Principal(org, carol, false), null, deployKey, "c-" + code);
        offboardings.offboard(admin, carol.id());

        AccessReviewService.Preview preview = reviews.preview(admin, AccessReview.Scope.ALL, null);
        assertEquals(3, preview.credentials());
        assertEquals(1, preview.identityCredentials());

        AccessReviewService.Detail review = start(AccessReview.DeadlineAction.REVOKE);
        assertEquals(3, review.items().size());
        AccessReviewItem item = item(review, alice, deployKey);
        assertEquals(a.id(), item.credentialId());
        ItemSnapshot snapshot = reviews.snapshotOf(item);
        assertEquals("Deploy key", snapshot.specName());
        assertEquals("Alice", snapshot.ownerName());
        assertEquals(List.of("ci-" + code), snapshot.readers());
        assertTrue(audit.byActor(org.id(), admin.user().id()).stream()
                .anyMatch(e -> e.action().equals("ACCESS_REVIEW_STARTED")));
    }

    @Test
    void aSourceReviewCoversOnlyThatSource() {
        active(alice, null, deployKey, "a-" + code);
        assertEquals(1, reviews.preview(admin, AccessReview.Scope.SOURCE, "apikey").credentials());
        assertThrows(CredrosterException.class, () -> reviews.start(admin, new AccessReviewService.StartInput("GitHub",
                AccessReview.Scope.SOURCE, "github", clock.instant().plus(Duration.ofDays(7)),
                AccessReview.DeadlineAction.FLAG)), "no credentials match");
    }

    @Test
    void overlappingReviewsAndBadDeadlinesAreRefused() {
        active(alice, null, deployKey, "a-" + code);
        assertThrows(CredrosterException.class, () -> reviews.start(admin, new AccessReviewService.StartInput("Soon",
                AccessReview.Scope.ALL, null, clock.instant().plus(Duration.ofHours(2)),
                AccessReview.DeadlineAction.FLAG)));
        assertThrows(CredrosterException.class, () -> reviews.start(admin, new AccessReviewService.StartInput("Late",
                AccessReview.Scope.ALL, null, clock.instant().plus(Duration.ofDays(120)),
                AccessReview.DeadlineAction.FLAG)));
        start(AccessReview.DeadlineAction.FLAG);
        CredrosterException e = assertThrows(CredrosterException.class, () -> reviews.start(admin,
                new AccessReviewService.StartInput("Second", AccessReview.Scope.SOURCE, "apikey",
                        clock.instant().plus(Duration.ofDays(7)), AccessReview.DeadlineAction.FLAG)));
        assertTrue(e.getMessage().contains("Q4 review"), e.getMessage());
        assertThrows(CredrosterException.class, () -> reviews.preview(alice, AccessReview.Scope.ALL, null));
    }

    // ---- answering ----

    @Test
    void ownersConfirmOrRevokeTheirOwn() {
        active(alice, null, deployKey, "a-" + code);
        Credential b = active(bob, null, registry, "b-" + code);
        AccessReviewService.Detail review = start(AccessReview.DeadlineAction.REVOKE);
        assertEquals(1, reviews.mine(alice).size());

        AccessReviewItem confirmed = reviews.decide(alice, item(review, alice, deployKey).id(),
                AccessReviewService.Decision.CONFIRM, null);
        assertEquals(AccessReviewItem.Status.CONFIRMED, confirmed.status());
        assertEquals(alice.user().id(), confirmed.decidedBy());
        assertThrows(CredrosterException.class, () -> reviews.decide(alice, confirmed.id(),
                AccessReviewService.Decision.CONFIRM, null), "answering twice");

        // Bob cannot see Alice's item.
        assertThrows(CredrosterException.class, () -> reviews.decide(bob, confirmed.id(),
                AccessReviewService.Decision.REVOKE, null));

        AccessReviewItem revoked = reviews.decide(bob, item(review, bob, registry).id(),
                AccessReviewService.Decision.REVOKE, "not used any more");
        assertEquals(AccessReviewItem.Status.REVOKED, revoked.status());
        assertEquals("UNSUPPORTED", revoked.outcome());
        assertEquals(CredentialState.REVOKED, credentials.get(bob, b.id()).state());

        // Changing one's mind: confirmed can become revoked.
        AccessReviewItem changed = reviews.decide(alice, confirmed.id(), AccessReviewService.Decision.REVOKE, null);
        assertEquals(AccessReviewItem.Status.REVOKED, changed.status());
        assertTrue(reviews.mine(alice).isEmpty());
    }

    @Test
    void adminsAnswerForIdentitiesAndForPeopleWithANote() {
        active(alice, null, deployKey, "a-" + code);
        active(admin, identity.id(), deployKey, "i-" + code);
        AccessReviewService.Detail review = start(AccessReview.DeadlineAction.REVOKE);
        AccessReviewItem identityItem = review.items().stream()
                .filter(i -> i.ownerId().equals(identity.id())).findFirst().orElseThrow();

        assertThrows(CredrosterException.class, () -> reviews.decide(alice, identityItem.id(),
                AccessReviewService.Decision.CONFIRM, null));
        assertEquals(AccessReviewItem.Status.CONFIRMED, reviews.decide(admin, identityItem.id(),
                AccessReviewService.Decision.CONFIRM, null).status());

        AccessReviewItem aliceItem = item(review, alice, deployKey);
        assertThrows(CredrosterException.class, () -> reviews.decide(admin, aliceItem.id(),
                AccessReviewService.Decision.CONFIRM, " "), "a note is required");
        AccessReviewItem onBehalf = reviews.decide(admin, aliceItem.id(), AccessReviewService.Decision.CONFIRM,
                "Alice is on leave; her team lead confirmed");
        assertEquals(admin.user().id(), onBehalf.decidedBy());
        assertEquals("Alice is on leave; her team lead confirmed", onBehalf.note());
    }

    @Test
    void aReplacedValueIsTheOneActedOn() {
        active(alice, null, deployKey, "a-" + code);
        AccessReviewService.Detail review = start(AccessReview.DeadlineAction.REVOKE);
        Credential replacement = active(alice, null, deployKey, "a2-" + code);

        AccessReviewItem revoked = reviews.decide(alice, item(review, alice, deployKey).id(),
                AccessReviewService.Decision.REVOKE, null);
        assertEquals(replacement.id(), revoked.decidedCredentialId());
        assertEquals(CredentialState.REVOKED, credentials.get(alice, replacement.id()).state());
    }

    // ---- the deadline ----

    @Test
    void atTheDeadlineUnansweredItemsAreRevokedByTheSystemActor() {
        Credential a = active(alice, null, deployKey, "a-" + code);
        tokens.create(alice, alice.user().id(), "ci-" + code, Set.of(deployKey.id()),
                clock.instant().plus(Duration.ofDays(29)));
        active(bob, null, registry, "b-" + code);
        AccessReviewService.Detail review = start(AccessReview.DeadlineAction.REVOKE);
        reviews.decide(bob, item(review, bob, registry).id(), AccessReviewService.Decision.CONFIRM, null);

        clock.advance(Duration.ofDays(14).plusMinutes(1));
        drain();

        AccessReviewService.Detail closed = reviews.get(admin, review.review().id());
        assertEquals(AccessReview.Status.CLOSED, closed.review().status());
        assertNull(closed.review().closedBy());
        assertEquals(AccessReviewItem.Status.AUTO_REVOKED, reload(review, item(review, alice, deployKey)).status());
        assertEquals(AccessReviewItem.Status.CONFIRMED, reload(review, item(review, bob, registry)).status());
        assertEquals(CredentialState.REVOKED, credentials.get(alice, a.id()).state());
        AuditEntry revocation = audit.forSubject(org.id(), alice.user().id()).stream()
                .filter(e -> e.action().equals("CREDENTIAL_REVOKED")).findFirst().orElseThrow();
        assertEquals("Access review", orgs.user(org.id(), revocation.actorId()).name());

        ReviewSummary summary = reviews.summaryOf(closed.review()).orElseThrow();
        assertEquals(1L, summary.counts().get("AUTO_REVOKED"));
        assertEquals(List.of("Alice"), summary.unanswered());

        // Admins are told: the started notice is resolved and a closed notice raised.
        List<AdminNotice> open = openNotices();
        assertEquals(List.of(NotificationEvent.ACCESS_REVIEW_CLOSED), open.stream().map(AdminNotice::event).toList());
        assertTrue(open.getFirst().summary().contains("Revoked at the deadline: 1"), open.getFirst().summary());
    }

    @Test
    void flaggingLeavesTheCredentialAndMarksIt() {
        Credential a = active(alice, null, deployKey, "a-" + code);
        AccessReviewService.Detail review = start(AccessReview.DeadlineAction.FLAG);
        reviews.closeNow(admin, review.review().id());

        assertEquals(AccessReviewItem.Status.FLAGGED, reload(review, item(review, alice, deployKey)).status());
        Credential still = credentials.get(alice, a.id());
        assertEquals(CredentialState.ACTIVE, still.state());
        assertEquals(Map.of(a.id(), "Q4 review"), reviews.flagged(org.id(), alice.user().id(), List.of(still)));

        // A later review that confirms it clears the flag.
        AccessReviewService.Detail next = start(AccessReview.DeadlineAction.FLAG);
        reviews.decide(alice, item(next, alice, deployKey).id(), AccessReviewService.Decision.CONFIRM, null);
        clock.advance(Duration.ofSeconds(1));
        reviews.closeNow(admin, next.review().id());
        assertTrue(reviews.flagged(org.id(), alice.user().id(), List.of(still)).isEmpty());
    }

    @Test
    void ownersOffboardedDuringAReviewAreGone() {
        active(alice, null, deployKey, "a-" + code);
        AccessReviewService.Detail review = start(AccessReview.DeadlineAction.REVOKE);
        offboardings.offboard(admin, alice.user().id());
        reviews.closeNow(admin, review.review().id());

        AccessReviewItem gone = reload(review, item(review, alice, deployKey));
        assertEquals(AccessReviewItem.Status.GONE, gone.status());
        assertEquals("the owner was offboarded", gone.outcome());
    }

    @Test
    void closedAndCancelledReviewsCannotBeAnswered() {
        active(alice, null, deployKey, "a-" + code);
        active(bob, null, registry, "b-" + code);
        AccessReviewService.Detail review = start(AccessReview.DeadlineAction.REVOKE);
        reviews.decide(bob, item(review, bob, registry).id(), AccessReviewService.Decision.CONFIRM, null);

        AccessReviewService.Detail cancelled = reviews.cancel(admin, review.review().id());
        assertEquals(AccessReview.Status.CANCELLED, cancelled.review().status());
        assertEquals(AccessReviewItem.Status.CANCELLED, reload(review, item(review, alice, deployKey)).status());
        assertEquals(AccessReviewItem.Status.CONFIRMED, reload(review, item(review, bob, registry)).status());
        assertThrows(CredrosterException.class, () -> reviews.decide(alice, item(review, alice, deployKey).id(),
                AccessReviewService.Decision.REVOKE, null));
        assertTrue(openNotices().isEmpty(), "the started notice is resolved");

        // The deadline job later finds nothing to do.
        clock.advance(Duration.ofDays(15));
        drain();
        assertEquals(AccessReview.Status.CANCELLED, reviews.get(admin, review.review().id()).review().status());
    }

    // ---- notifications ----

    @Test
    void ownersAreAskedAndRemindedOnce() {
        active(alice, null, deployKey, "a-" + code);
        active(bob, null, registry, "b-" + code);
        AccessReviewService.Detail review = start(AccessReview.DeadlineAction.REVOKE);
        drain();
        assertEquals(1, mail.to(email("alice")).size());
        assertTrue(mail.to(email("alice")).getFirst().subject().contains("please review 1 credential"));
        assertEquals(NotificationEvent.ACCESS_REVIEW_STARTED, openNotices().getFirst().event());

        reviews.decide(bob, item(review, bob, registry).id(), AccessReviewService.Decision.CONFIRM, null);
        reminders.run();
        drain();
        assertEquals(1, mail.to(email("alice")).size(), "no reminder a week before a two-week deadline");

        clock.advance(Duration.ofDays(8));
        reminders.run();
        reminders.run();
        drain();
        assertEquals(2, mail.to(email("alice")).size());
        assertTrue(mail.to(email("alice")).get(1).subject().contains("still to review"));
        assertEquals(1, mail.to(email("bob")).size(), "Bob answered, so he is not reminded");

        clock.advance(Duration.ofDays(5).plusHours(12));
        reminders.run();
        drain();
        assertEquals(3, mail.to(email("alice")).size());
    }

    @Test
    void aReviewStartedInsideAThresholdSkipsThatReminder() {
        active(alice, null, deployKey, "a-" + code);
        reviews.start(admin, new AccessReviewService.StartInput("Short", AccessReview.Scope.ALL, null,
                clock.instant().plus(Duration.ofDays(3)), AccessReview.DeadlineAction.FLAG));
        drain();
        reminders.run();
        drain();
        assertEquals(1, mail.to(email("alice")).size(), "only the start email");
        assertTrue(AccessReviewReminderHandler.threshold(new AccessReview(UUID.randomUUID(), org.id(), "x",
                AccessReview.Scope.ALL, null, Instant.parse("2026-12-10T00:00:00Z"), AccessReview.DeadlineAction.FLAG,
                AccessReview.Status.OPEN, admin.user().id(), Instant.parse("2026-12-01T00:00:00Z"), null, null, null),
                Instant.parse("2026-12-09T12:00:00Z")).isPresent());
    }
}
