package dev.credroster.notification;

import dev.credroster.adminapi.AdminApiKeyService;
import dev.credroster.credential.Credential;
import dev.credroster.credential.CredentialRepository;
import dev.credroster.credential.CredentialService;
import dev.credroster.credential.CredentialState;
import dev.credroster.credential.CredentialValidator;
import dev.credroster.exchange.ExchangeTokenService;
import dev.credroster.job.JobContext;
import dev.credroster.job.JobQueue;
import dev.credroster.job.JobRunner;
import dev.credroster.job.RetryLaterException;
import dev.credroster.leak.LeakService;
import dev.credroster.offboarding.OffboardingService;
import dev.credroster.org.Organization;
import dev.credroster.org.OrganizationService;
import dev.credroster.org.OrganizationUser;
import dev.credroster.org.Principal;
import dev.credroster.secretstore.PlatformSecrets;
import dev.credroster.secretstore.SecretStoreRegistry;
import dev.credroster.secretstore.SecretValue;
import dev.credroster.settings.OrganizationSettingsService;
import dev.credroster.source.SourceConfigService;
import dev.credroster.spec.CredentialSpec;
import dev.credroster.spec.CredentialSpecService;
import dev.credroster.support.FakeMailSender;
import dev.credroster.support.FakeSource;
import dev.credroster.support.MutableClock;
import io.micronaut.test.extensions.junit5.annotation.MicronautTest;
import io.micronaut.transaction.TransactionOperations;
import jakarta.inject.Inject;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@MicronautTest(transactional = false)
class NotificationTest {

    static FakeSource source;

    @Inject OrganizationService orgs;
    @Inject OrganizationSettingsService orgSettings;
    @Inject CredentialSpecService specs;
    @Inject SourceConfigService sourceConfig;
    @Inject CredentialService credentials;
    @Inject CredentialRepository credentialRows;
    @Inject CredentialValidator validator;
    @Inject ExchangeTokenService tokens;
    @Inject AdminApiKeyService apiKeys;
    @Inject OffboardingService offboardings;
    @Inject LeakService leaks;
    @Inject SecretStoreRegistry stores;
    @Inject PlatformSecrets platform;
    @Inject NotificationService service;
    @Inject Notifier notifier;
    @Inject NotificationSweepHandler sweep;
    @Inject NotificationDeliverHandler deliver;
    @Inject NotificationDeliveryRepository deliveries;
    @Inject AdminNoticeRepository notices;
    @Inject JobRunner jobs;
    @Inject JobQueue queue;
    @Inject FakeMailSender mail;
    @Inject MutableClock clock;
    @Inject TransactionOperations<Connection> tx;

    Organization org;
    Principal admin;
    Principal alice;
    OrganizationUser bob;
    CredentialSpec spec;
    String code;
    String aliceEmail;
    String channelEmail;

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
        code = "n" + UUID.randomUUID().toString().substring(0, 8);
        org = orgs.create("Notify org", code, null, "credroster-admin");
        OrganizationUser adminUser = orgs.findOrProvisionPerson(org, "admin-" + code + "@example.com", "Admin");
        admin = new Principal(org, adminUser, true);
        orgSettings.saveSecretStore(admin, new OrganizationSettingsService.SecretStoreInput(OrganizationSettingsService.StoreMode.MEMORY));
        org = orgSettings.saveTokens(admin, Duration.ofDays(30).toHours(), 24);
        admin = new Principal(org, adminUser, true);
        sourceConfig.save(admin, "apikey", null, Map.of("probeUrl", source.probeUrl()));
        spec = specs.create(admin, "Deploy key", "apikey", "Deploy key", null, Set.of(), true, null);
        aliceEmail = "alice-" + code + "@example.com";
        alice = new Principal(org, orgs.findOrProvisionPerson(org, aliceEmail, "Alice"), false);
        bob = orgs.findOrProvisionPerson(org, "bob-" + code + "@example.com", "Bob");
        channelEmail = "security-" + code + "@example.com";
        service.save(admin, new NotificationService.SettingsInput(true, "localhost", 2525, SmtpSecurity.NONE, null,
                null, "credroster@example.com", "Credroster"));
        service.createChannel(admin, new NotificationService.ChannelInput("Security", channelEmail,
                Arrays.stream(NotificationEvent.values()).filter(NotificationEvent::subscribable).toList(), true));
    }

    /** Runs every due job, including other tests' (the database is shared), until none is left. */
    void drain() {
        while (jobs.runDue() > 0) {
            // keep going
        }
    }

    Credential active(Principal who, UUID subject, String token) {
        source.accept(token);
        Credential c = credentials.submit(who, subject, spec.id(), SecretValue.of(token));
        drain();
        Credential checked = credentials.get(who, c.id());
        assertEquals(CredentialState.ACTIVE, checked.state());
        return checked;
    }

    /** Moves past the validation interval so every credential is checked again. */
    void recheck() {
        clock.advance(Duration.ofHours(7));
        drain();
    }

    List<AdminNotice> openNotices() {
        return notices.findByOrganizationIdAndResolvedAtIsNullOrderByCreatedAtDesc(org.id());
    }

    void setExpiry(Credential c, Instant expiry) {
        Credential row = credentialRows.findById(c.id()).orElseThrow();
        credentialRows.update(row.validated(row.state(), row.stateReason(), row.verification(), null, expiry,
                clock.instant()));
    }

    // ---- credential checks ----

    @Test
    void degradedCredentialTellsTheOwnerAndTheAdmins() {
        Credential c = active(alice, null, "good-" + code);
        stores.delete(org, c.valueReference());
        recheck();

        assertEquals(CredentialState.DEGRADED, credentials.get(alice, c.id()).state());
        assertEquals(1, mail.to(aliceEmail).size());
        MailSender.Mail sent = mail.to(aliceEmail).getFirst();
        assertTrue(sent.subject().contains("Deploy key is degraded"), sent.subject());
        assertTrue(sent.text().contains("value is missing from the secret store"), sent.text());
        assertEquals(1, mail.to(channelEmail).size());
        assertEquals(List.of(NotificationEvent.CREDENTIAL_DEGRADED), openNotices().stream().map(AdminNotice::event)
                .toList());

        // Checked again while still degraded: nothing new.
        recheck();
        assertEquals(1, mail.to(aliceEmail).size());

        // Revoked: the sweep resolves the notice.
        credentials.revoke(alice, c.id());
        sweep.run();
        assertTrue(openNotices().isEmpty());
    }

    @Test
    void credentialRevokedAtTheSourceTellsTheOwnerAndTheAdmins() {
        Credential c = active(alice, null, "good-" + code);
        source.reject("good-" + code);
        recheck();

        Credential now = credentials.get(alice, c.id());
        assertEquals(CredentialState.REVOKED, now.state());
        assertEquals(CredentialValidator.REVOKED_AT_PROVIDER, now.sourceRevocation());
        assertEquals(1, mail.to(aliceEmail).size());
        assertEquals(1, mail.to(channelEmail).size());
        assertEquals(NotificationEvent.CREDENTIAL_REVOKED_AT_SOURCE, openNotices().getFirst().event());
    }

    @Test
    void rejectedValueTellsOnlyItsOwner() {
        credentials.submit(alice, null, spec.id(), SecretValue.of("never-valid-" + code));
        drain();

        assertEquals(1, mail.to(aliceEmail).size());
        assertTrue(mail.to(aliceEmail).getFirst().subject().contains("was not accepted"));
        assertTrue(mail.to(channelEmail).isEmpty());
        assertTrue(openNotices().isEmpty());
    }

    @Test
    void expiredCredentialTellsItsOwner() {
        Credential c = active(alice, null, "good-" + code);
        setExpiry(c, clock.instant().minus(Duration.ofHours(1)));
        source.reject("good-" + code);
        recheck();

        assertEquals(CredentialState.EXPIRED, credentials.get(alice, c.id()).state());
        assertEquals(1, mail.to(aliceEmail).size());
        assertTrue(mail.to(aliceEmail).getFirst().subject().contains("has expired"));
        assertTrue(openNotices().isEmpty(), "a person's own expired credential does not fill the admin banner");
    }

    @Test
    void identityCredentialsGoToTheAdmins() {
        OrganizationUser identity = orgs.createIdentity(admin, "deployer-" + code);
        credentials.submit(admin, identity.id(), spec.id(), SecretValue.of("never-valid-" + code));
        drain();

        assertEquals(1, mail.to(channelEmail).size());
        assertEquals(NotificationEvent.CREDENTIAL_REJECTED, openNotices().getFirst().event());
        assertEquals("/admin/identities/" + identity.id(), openNotices().getFirst().link());
        assertTrue(mail.to(admin.user().email()).isEmpty(), "admins are reached through channels, not one by one");
    }

    @Test
    void twoInstancesCheckingTheSameCredentialNotifyOnce() throws Exception {
        Credential c = active(alice, null, "good-" + code);
        source.reject("good-" + code);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        for (int i = 0; i < 2; i++) {
            pool.submit(() -> {
                start.await();
                return validator.validate(c.id());
            });
        }
        start.countDown();
        pool.shutdown();
        assertTrue(pool.awaitTermination(30, TimeUnit.SECONDS));
        drain();

        assertEquals(1, mail.to(aliceEmail).size());
        assertEquals(1, openNotices().size());
    }

    // ---- the expiry sweep ----

    @Test
    void expiringCredentialIsAnnouncedAtFourteenAndThreeDays() {
        Credential c = active(alice, null, "good-" + code);
        setExpiry(c, clock.instant().plus(Duration.ofDays(20)));

        sweep.run();
        drain();
        assertTrue(mail.to(aliceEmail).isEmpty());

        clock.advance(Duration.ofDays(7));
        sweep.run();
        sweep.run();
        drain();
        assertEquals(1, mail.to(aliceEmail).size());
        assertTrue(mail.to(aliceEmail).getFirst().subject().contains("expires within 14 days"));
        assertTrue(mail.to(channelEmail).isEmpty(), "a person's own expiring credential is theirs to handle");

        clock.advance(Duration.ofDays(11));
        sweep.run();
        drain();
        assertEquals(2, mail.to(aliceEmail).size());
        assertTrue(mail.to(aliceEmail).get(1).subject().contains("expires within 3 days"));
    }

    @Test
    void valueFirstSeenCloseToExpiryGetsOnlyTheLastNotice() {
        Credential c = active(alice, null, "good-" + code);
        setExpiry(c, clock.instant().plus(Duration.ofDays(2)));

        sweep.run();
        drain();
        assertEquals(1, mail.to(aliceEmail).size());
        assertTrue(mail.to(aliceEmail).getFirst().subject().contains("3 days"));
    }

    @Test
    void concurrentSweepsAnnounceOnce() throws Exception {
        Credential c = active(alice, null, "good-" + code);
        setExpiry(c, clock.instant().plus(Duration.ofDays(10)));
        ExecutorService pool = Executors.newFixedThreadPool(3);
        CountDownLatch start = new CountDownLatch(1);
        for (int i = 0; i < 3; i++) {
            pool.submit(() -> {
                start.await();
                sweep.run();
                return null;
            });
        }
        start.countDown();
        pool.shutdown();
        assertTrue(pool.awaitTermination(30, TimeUnit.SECONDS));
        drain();

        assertEquals(1, mail.to(aliceEmail).size());
    }

    @Test
    void exchangeTokensAreAnnouncedOnlyIfTheyLivedLongerThanTheThreshold() {
        active(alice, null, "good-" + code);
        tokens.create(alice, alice.user().id(), "short-" + code, Set.of(spec.id()),
                clock.instant().plus(Duration.ofDays(2)));
        tokens.create(alice, alice.user().id(), "ci-" + code, Set.of(spec.id()),
                clock.instant().plus(Duration.ofDays(7)));

        sweep.run();
        drain();
        assertTrue(mail.to(aliceEmail).isEmpty(), "neither was made before its threshold");

        clock.advance(Duration.ofDays(4).plusHours(1));
        sweep.run();
        drain();
        assertEquals(1, mail.to(aliceEmail).size());
        assertTrue(mail.to(aliceEmail).getFirst().subject().contains("ci-" + code));
    }

    @Test
    void expiringAdminApiKeyRaisesANotice() {
        apiKeys.create(admin, "terraform-" + code, clock.instant().plus(Duration.ofDays(20)));
        clock.advance(Duration.ofDays(7));
        sweep.run();
        drain();

        assertEquals(NotificationEvent.ADMIN_API_KEY_EXPIRING, openNotices().getFirst().event());
        assertEquals(1, mail.to(channelEmail).size());
    }

    // ---- offboarding and leaks ----

    @Test
    void offboardingRaisesANotice() {
        offboardings.offboard(admin, bob.id());
        drain();

        AdminNotice notice = openNotices().getFirst();
        assertEquals(NotificationEvent.OFFBOARDING_FINISHED, notice.event());
        assertTrue(notice.title().contains("Bob was offboarded"));
        assertEquals(1, mail.to(channelEmail).size());
    }

    @Test
    void leakMatchTellsTheOwnerAndTheAdminsAndNothingSecretIsSent() {
        String value = "good-" + code;
        active(alice, null, value);

        leaks.lookup(admin, SecretValue.of("unknown-" + code));
        drain();
        assertTrue(openNotices().isEmpty());

        leaks.lookup(admin, SecretValue.of(value));
        drain();
        assertEquals(NotificationEvent.LEAK_REPORTED, openNotices().getFirst().event());
        assertEquals(1, mail.to(aliceEmail).size());
        assertEquals(1, mail.to(channelEmail).size());
        for (MailSender.Mail m : mail.sent) {
            assertFalse(m.text().contains(value) || m.subject().contains(value), "the value must never be emailed");
        }
        openNotices().forEach(n -> assertFalse(n.summary().contains(value)));
    }

    // ---- delivery ----

    @Test
    void aDeliveryRunTwiceSendsOnce() {
        offboardings.offboard(admin, bob.id());
        NotificationDelivery delivery = service.recentDeliveries(admin, 10).getFirst();

        deliver.handle(new JobContext(UUID.randomUUID(), delivery.id().toString(), 1));
        deliver.handle(new JobContext(UUID.randomUUID(), delivery.id().toString(), 1));
        drain();

        assertEquals(1, mail.to(channelEmail).size());
        assertEquals(NotificationDelivery.Status.SENT, deliveries.findById(delivery.id()).orElseThrow().status());
    }

    @Test
    void emailThatKeepsFailingRaisesANoticeThatTheNextSuccessResolves() {
        mail.failFor.add(channelEmail);
        offboardings.offboard(admin, bob.id());
        NotificationDelivery delivery = service.recentDeliveries(admin, 10).getFirst();
        for (int attempt = 1; attempt < JobRunner.MAX_ATTEMPTS; attempt++) {
            int a = attempt;
            assertThrows(RetryLaterException.class,
                    () -> deliver.handle(new JobContext(UUID.randomUUID(), delivery.id().toString(), a)));
        }
        deliver.handle(new JobContext(UUID.randomUUID(), delivery.id().toString(), JobRunner.MAX_ATTEMPTS));

        NotificationDelivery failed = deliveries.findById(delivery.id()).orElseThrow();
        assertEquals(NotificationDelivery.Status.FAILED, failed.status());
        assertEquals("Connection refused", failed.lastError());
        assertTrue(openNotices().stream().anyMatch(n -> n.event() == NotificationEvent.EMAIL_FAILING));

        mail.failFor.remove(channelEmail);
        offboardings.offboard(admin, orgs.findOrProvisionPerson(org, "carol-" + code + "@example.com", "Carol").id());
        drain();
        assertTrue(openNotices().stream().noneMatch(n -> n.event() == NotificationEvent.EMAIL_FAILING));
    }

    @Test
    void nothingIsRecordedWhenTheCausingTransactionRollsBack() {
        assertThrows(IllegalStateException.class, () -> tx.executeWrite(status -> {
            notifier.publish(new Notification(org.id(), NotificationEvent.LEAK_REPORTED, Set.of(alice.user().id()),
                    true, "rolled back", List.of(), null, null, null));
            throw new IllegalStateException("the action failed");
        }));
        drain();

        assertTrue(openNotices().isEmpty());
        assertTrue(mail.to(aliceEmail).isEmpty());
    }

    @Test
    void withoutEmailSetUpNoticesStillAppear() {
        service.save(admin, new NotificationService.SettingsInput(true, null, null, null, null, null, null, null));
        offboardings.offboard(admin, bob.id());
        drain();

        assertEquals(1, openNotices().size());
        assertTrue(mail.to(channelEmail).isEmpty());
    }

    @Test
    void ownerEmailsCanBeTurnedOff() {
        service.save(admin, new NotificationService.SettingsInput(false, "localhost", 2525, SmtpSecurity.NONE, null,
                null, "credroster@example.com", null));
        credentials.submit(alice, null, spec.id(), SecretValue.of("never-valid-" + code));
        drain();

        assertTrue(mail.to(aliceEmail).isEmpty());
    }

    // ---- settings, notices and the job queue ----

    @Test
    void smtpPasswordIsKeptInTheSecretStore() {
        NotificationSettings saved = service.save(admin, new NotificationService.SettingsInput(true,
                "localhost", 587, SmtpSecurity.STARTTLS, "mailer", "s3cret-" + code, "credroster@example.com",
                null));
        assertNotNull(saved.smtpPasswordRef());
        assertEquals("s3cret-" + code, platform.get(saved.smtpPasswordRef()).orElseThrow().reveal());

        // Blank keeps it; no username drops it.
        saved = service.save(admin, new NotificationService.SettingsInput(true, "localhost", 587,
                SmtpSecurity.STARTTLS, "mailer", "", "credroster@example.com", null));
        assertEquals("s3cret-" + code, platform.get(saved.smtpPasswordRef()).orElseThrow().reveal());
        String ref = saved.smtpPasswordRef();
        saved = service.save(admin, new NotificationService.SettingsInput(true, "localhost", 587,
                SmtpSecurity.STARTTLS, null, null, "credroster@example.com", null));
        assertEquals(null, saved.smtpPasswordRef());
        assertTrue(platform.get(ref).isEmpty());
    }

    @Test
    void settingsAndChannelsAreValidated() {
        assertThrows(RuntimeException.class, () -> service.save(admin, new NotificationService.SettingsInput(true,
                "localhost", 587, SmtpSecurity.STARTTLS, null, null, "not an address", null)));
        assertThrows(RuntimeException.class, () -> service.save(admin, new NotificationService.SettingsInput(true,
                "localhost", 70000, SmtpSecurity.STARTTLS, null, null, "credroster@example.com", null)));
        assertThrows(RuntimeException.class, () -> service.createChannel(admin, new NotificationService.ChannelInput(
                "Other", "Team <team@example.com>", EnumSet.of(NotificationEvent.LEAK_REPORTED), true)));
        assertThrows(RuntimeException.class, () -> service.createChannel(admin, new NotificationService.ChannelInput(
                "Other", "team@example.com", EnumSet.of(NotificationEvent.EMAIL_FAILING), true)));
        assertThrows(RuntimeException.class, () -> service.createChannel(admin, new NotificationService.ChannelInput(
                "Security", "team@example.com", EnumSet.of(NotificationEvent.LEAK_REPORTED), true)));
        assertThrows(RuntimeException.class, () -> service.settings(alice));
    }

    @Test
    void dismissingANoticeDismissesItForEveryAdmin() {
        offboardings.offboard(admin, bob.id());
        AdminNotice notice = openNotices().getFirst();
        assertEquals(1, service.openNoticeCount(admin));
        assertEquals(0, service.openNoticeCount(alice));

        service.dismiss(admin, notice.id());

        assertEquals(0, service.openNoticeCount(admin));
        assertEquals(admin.user().id(), notices.findById(notice.id()).orElseThrow().resolvedBy());
    }

    @Test
    void enqueueOnceKeepsOnePendingJobPerKey() {
        String key = "test.once-" + code;
        Instant later = clock.instant().plus(Duration.ofDays(365));
        assertTrue(queue.enqueueOnce("test.once", key, "", later));
        assertFalse(queue.enqueueOnce("test.once", key, "", later));
    }
}
