package dev.credroster.web;

import dev.credroster.credential.CredentialService;
import dev.credroster.exchange.ExchangeTokenService;
import dev.credroster.job.JobRunner;
import dev.credroster.org.DefaultOrganization;
import dev.credroster.org.Organization;
import dev.credroster.org.OrganizationService;
import dev.credroster.org.Principal;
import dev.credroster.source.SourceConfigService;
import dev.credroster.secretstore.SecretValue;
import dev.credroster.settings.OrganizationSettingsService;
import dev.credroster.spec.CredentialSpec;
import dev.credroster.spec.CredentialSpecService;
import dev.credroster.support.FakeSource;
import io.micronaut.context.annotation.Property;
import io.micronaut.test.extensions.junit5.annotation.MicronautTest;
import io.micronaut.test.support.TestPropertyProvider;
import org.junit.jupiter.api.TestInstance;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Set;

/**
 * Not a test: boots the real app on a fixed port with seeded data so a browser can be pointed at it. Run with
 * {@code -Ddevserver=minutes}. Sign in at /__login?user=email|role&next=/path.
 */
@MicronautTest(transactional = false)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Property(name = "micronaut.server.port", value = "18080")
@Property(name = "credroster.jobs.enabled", value = "true")
@Property(name = "credroster.default-org.name", value = "Acme Platform")
@Property(name = "credroster.default-org.domain", value = "example.com")
@EnabledIfSystemProperty(named = "devserver", matches = "\\d+")
class DevServer implements TestPropertyProvider {

    /**
     * Credroster's own secret store is the in-memory stand-in unless CREDROSTER_SECRET_STORE_PLATFORM_TYPE (and its fields)
     * are set in the environment, as for a real deployment.
     */
    @Override
    public Map<String, String> getProperties() {
        return Map.of();
    }


    @Inject OrganizationService orgs;
    @Inject DefaultOrganization defaultOrganization;
    @Inject OrganizationSettingsService settings;
    @Inject CredentialSpecService specs;
    @Inject SourceConfigService sourceConfig;
    @Inject CredentialService credentials;
    @Inject ExchangeTokenService tokens;
    @Inject JobRunner jobs;

    @Test
    void serve() throws Exception {
        try (FakeSource source = new FakeSource()) {
            source.accept("good-key");
            Organization org = defaultOrganization.get();
            var adminUser = orgs.findOrProvisionPerson(org, "root@example.com", "Rhea Root");
            Principal admin = new Principal(org, adminUser, true);
            settings.saveSecretStore(admin, new OrganizationSettingsService.SecretStoreInput(OrganizationSettingsService.StoreMode.MEMORY));
            org = settings.saveTokens(admin, Duration.ofDays(14).toHours(), 24);
            admin = new Principal(org, adminUser, true);
            sourceConfig.save(admin, "apikey", null, Map.of("probeUrl", source.probeUrl()));
            CredentialSpec spec = specs.create(admin, "deploy-key", "apikey", "Key used by the deploy pipeline",
                    "Ask the platform team for a key and paste it here.", Set.of(), true, null);
            specs.create(admin, "registry-read", "apikey", "Read access to the package registry", null, Set.of(), true,
                    null);
            Principal alice = new Principal(org, orgs.findOrProvisionPerson(org, "alice@example.com", "Alice Archer"),
                    false);

            credentials.submit(alice, null, spec.id(), SecretValue.of("good-key"));
            credentials.submit(alice, null, spec.id(), SecretValue.of("bad-key"));
            jobs.runDue();
            var revoked = credentials.submit(alice, null, spec.id(), SecretValue.of("good-key"));
            jobs.runDue();
            credentials.revoke(alice, revoked.id());
            tokens.create(alice, null, "ci-pipeline", Set.of(spec.id()), Instant.now().plus(Duration.ofHours(6)));
            orgs.createIdentity(admin, "ci-bot");
            orgs.addPerson(admin, "sam@example.com", "Sam Stone", false);

            System.out.println("DEVSERVER READY http://127.0.0.1:18080");
            Thread.sleep(Duration.ofMinutes(Long.parseLong(System.getProperty("devserver"))).toMillis());
        }
    }
}
