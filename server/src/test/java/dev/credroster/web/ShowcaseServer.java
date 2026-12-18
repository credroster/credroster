package dev.credroster.web;

import com.sun.net.httpserver.HttpServer;
import dev.credroster.credential.CredentialService;
import dev.credroster.exchange.ExchangeTokenService;
import dev.credroster.job.JobRunner;
import dev.credroster.org.DefaultOrganization;
import dev.credroster.org.Organization;
import dev.credroster.org.OrganizationService;
import dev.credroster.org.OrganizationUser;
import dev.credroster.org.Principal;
import dev.credroster.review.AccessReview;
import dev.credroster.review.AccessReviewService;
import dev.credroster.secretstore.SecretValue;
import dev.credroster.settings.OrganizationSettingsService;
import dev.credroster.source.ApiKeySources;
import dev.credroster.source.SourceConfigService;
import dev.credroster.team.TeamMembership;
import dev.credroster.team.TeamService;
import dev.credroster.spec.CredentialSpec;
import dev.credroster.spec.CredentialSpecService;
import dev.credroster.workload.WorkloadIdentityService;
import io.micronaut.context.annotation.Property;
import io.micronaut.security.authentication.Authentication;
import io.micronaut.test.extensions.junit5.annotation.MicronautTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Not a test: like {@link DevServer}, but seeded with a realistic organization for the website's screenshots (people,
 * GitHub and API key sources, verified and rejected credentials, applications that read them, an identity with a
 * trust policy, an open access review, two teams with shared credentials). A stand-in GitHub and API service answer the checks locally.
 * Run with {@code -Dshowcase=minutes}; sign in at /__login?user=root@example.com|credroster-admins&next=/path.
 */
@MicronautTest(transactional = false)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Property(name = "micronaut.server.port", value = "18090")
@Property(name = "credroster.jobs.enabled", value = "true")
@Property(name = "credroster.default-org.name", value = "Example")
@Property(name = "credroster.default-org.domain", value = "example.com")
@EnabledIfSystemProperty(named = "showcase", matches = "\\d+")
class ShowcaseServer {

    private static final String BASE = "http://127.0.0.1:18090";
    private static final DateTimeFormatter GITHUB_EXPIRY = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss 'UTC'");

    @Inject OrganizationService orgs;
    @Inject DefaultOrganization defaultOrganization;
    @Inject OrganizationSettingsService settings;
    @Inject CredentialSpecService specs;
    @Inject SourceConfigService sourceConfig;
    @Inject ApiKeySources apiKeySources;
    @Inject CredentialService credentials;
    @Inject ExchangeTokenService tokens;
    @Inject WorkloadIdentityService trust;
    @Inject AccessReviewService reviews;
    @Inject JobRunner jobs;
    @Inject TeamService teams;
    @Inject TeamMembership membership;

    /** A GitHub stand-in: each token has a login, the scopes it reports and an expiry. */
    record GitHubToken(String login, String scopes, Instant expiry) {
    }

    private final Map<String, GitHubToken> github = new ConcurrentHashMap<>();
    private final Set<String> apiKeys = ConcurrentHashMap.newKeySet();
    private final HttpClient http = HttpClient.newHttpClient();

    private HttpServer fakeServices() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/user", ex -> {
            String auth = ex.getRequestHeaders().getFirst("Authorization");
            GitHubToken t = auth == null ? null : github.get(auth.replaceFirst("(?i)^(bearer|token) ", ""));
            byte[] body = (t == null ? "{\"message\":\"Bad credentials\"}" : "{\"login\":\"" + t.login() + "\"}")
                    .getBytes(StandardCharsets.UTF_8);
            if (t != null) {
                ex.getResponseHeaders().add("X-OAuth-Scopes", t.scopes());
                ex.getResponseHeaders().add("GitHub-Authentication-Token-Expiration",
                        LocalDateTime.ofInstant(t.expiry(), ZoneOffset.UTC).format(GITHUB_EXPIRY));
            }
            ex.sendResponseHeaders(t == null ? 401 : 200, body.length);
            ex.getResponseBody().write(body);
            ex.close();
        });
        server.createContext("/credentials/revoke", ex -> {
            ex.sendResponseHeaders(202, -1);
            ex.close();
        });
        server.createContext("/probe", ex -> {
            String auth = ex.getRequestHeaders().getFirst("Authorization");
            boolean ok = auth != null && apiKeys.contains(auth.replace("Bearer ", ""));
            byte[] body = "{}".getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(ok ? 200 : 401, body.length);
            ex.getResponseBody().write(body);
            ex.close();
        });
        server.start();
        return server;
    }

    private void read(String token, String spec, int times) throws Exception {
        for (int i = 0; i < times; i++) {
            HttpResponse<String> r = http.send(HttpRequest.newBuilder(URI.create(BASE + "/api/v1/credentials/" + spec))
                    .header("Authorization", "Bearer " + token).GET().build(), HttpResponse.BodyHandlers.ofString());
            if (r.statusCode() != 200) {
                System.out.println("SHOWCASE read " + spec + " answered " + r.statusCode() + ": " + r.body());
            }
        }
    }

    private Principal person(Organization org, String email, String name) {
        return new Principal(org, orgs.findOrProvisionPerson(org, email, name), false);
    }

    /** Signs a person in with these groups, as the identity provider would send them: teams are created and seen. */
    private Principal signIn(Principal person, String... groups) {
        String email = person.user().email();
        Authentication auth = Authentication.build(email, List.of(groups), Map.of("email", email, "name", email));
        return new Principal(person.org(), person.user(), person.admin(),
                membership.signedIn(person.org(), person.user(), auth));
    }

    /** The person's teams as they are now (after a team admin was assigned). */
    private Principal again(Principal person) {
        return new Principal(person.org(), person.user(), person.admin(),
                membership.roles(person.org().id(), person.user(), person.teams().claims()));
    }

    private TeamService.View team(Principal admin, String value) {
        return teams.list(admin).stream().filter(v -> value.equals(v.team().claimValue())).findFirst().orElseThrow();
    }

    @Test
    void serve() throws Exception {
        HttpServer fake = fakeServices();
        String fakeBase = "http://127.0.0.1:" + fake.getAddress().getPort();
        Instant in90 = Instant.now().plus(90, ChronoUnit.DAYS);
        Instant in30 = Instant.now().plus(30, ChronoUnit.DAYS);
        try {
            Organization org = defaultOrganization.get();
            var adminUser = orgs.findOrProvisionPerson(org, "root@example.com", "Rhea Root");
            Principal admin = new Principal(org, adminUser, true);
            settings.saveSecretStore(admin, new OrganizationSettingsService.SecretStoreInput(OrganizationSettingsService.StoreMode.MEMORY));
            org = settings.saveTokens(admin, Duration.ofDays(30).toHours(), 24);
            admin = new Principal(org, adminUser, true);

            // Sources: GitHub (answered by the stand-in) and two API key services.
            sourceConfig.save(admin, "github", fakeBase, Map.of());
            apiKeySources.create(admin, "openai", "OpenAI", null);
            sourceConfig.save(admin, "apikey:openai", null, Map.of("name", "OpenAI", "probeUrl", fakeBase + "/probe"));
            apiKeySources.create(admin, "datadog", "Datadog", null);
            sourceConfig.save(admin, "apikey:datadog", null, Map.of("name", "Datadog", "probeUrl", fakeBase + "/probe"));

            CredentialSpec packages = specs.create(admin, "GitHub packages (read)", "github-packages", "github",
                    "Pulls container images and packages in CI.",
                    "Create a classic token with only read:packages, expiring in 90 days.", Set.of("read:packages"),
                    false, null);
            CredentialSpec release = specs.create(admin, "GitHub release", "github-release", "github",
                    "Publishes releases and packages from the main branch.",
                    "Create a classic token with repo and write:packages.", Set.of("repo", "write:packages"), false,
                    null);
            CredentialSpec openai = specs.create(admin, "OpenAI API key", "openai-api", "apikey:openai",
                    "Used by the support assistant.", "Create a project key at platform.openai.com.", Set.of(), true,
                    null);
            CredentialSpec datadog = specs.create(admin, "Datadog API key", "datadog-api", "apikey:datadog",
                    "Sends deploy events and metrics.", "Create an API key under Organization settings.", Set.of(),
                    true, null);

            // People and their credentials.
            Principal alice = person(org, "alice@example.com", "Alice Archer");
            Principal ben = person(org, "ben@example.com", "Ben Okafor");
            Principal priya = person(org, "priya@example.com", "Priya Shah");
            orgs.addPerson(admin, "sam@example.com", "Sam Stone", false);

            github.put("ghp_alice_packages_example", new GitHubToken("alice-archer", "read:packages", in90));
            github.put("ghp_ben_release_example", new GitHubToken("bokafor", "repo, write:packages", in30));
            github.put("ghp_ben_packages_example", new GitHubToken("bokafor", "read:packages", in90));
            github.put("ghp_priya_overscoped_example", new GitHubToken("priya-s", "read:packages, repo, admin:org", in90));
            github.put("ghp_release_bot_example", new GitHubToken("example-release-bot", "repo, write:packages", in90));
            apiKeys.add("sk-example-alice-openai");
            apiKeys.add("dd-example-alice-datadog");

            credentials.submit(alice, null, packages.id(), SecretValue.of("ghp_alice_packages_example"));
            credentials.submit(alice, null, openai.id(), SecretValue.of("sk-example-alice-openai"));
            credentials.submit(alice, null, datadog.id(), SecretValue.of("dd-example-alice-datadog"));
            credentials.submit(ben, null, release.id(), SecretValue.of("ghp_ben_release_example"));
            credentials.submit(ben, null, packages.id(), SecretValue.of("ghp_ben_packages_example"));
            credentials.submit(priya, null, packages.id(), SecretValue.of("ghp_priya_overscoped_example"));

            OrganizationUser releaseBot = orgs.createIdentity(admin, "release-bot");
            credentials.submit(admin, releaseBot.id(), release.id(), SecretValue.of("ghp_release_bot_example"));
            orgs.createIdentity(admin, "platform-ci");
            jobs.runDue();
            Thread.sleep(2000);
            jobs.runDue();

            // Applications that read them, so the dependency map has something to show.
            Instant expiry = Instant.now().plus(Duration.ofDays(20));
            String deploy = tokens.create(alice, null, "deploy-pipeline", Set.of(packages.id(), datadog.id()), expiry).value();
            String releaseJob = tokens.create(alice, null, "release-job", Set.of(packages.id()), expiry).value();
            String assistant = tokens.create(alice, null, "support-assistant", Set.of(openai.id()), expiry).value();
            String nightly = tokens.create(ben, null, "nightly-build", Set.of(packages.id(), release.id()), expiry).value();
            String bot = tokens.create(admin, releaseBot.id(), "release-pipeline", Set.of(release.id()), expiry).value();
            read(deploy, "github-packages", 6);
            read(deploy, "datadog-api", 6);
            read(releaseJob, "github-packages", 3);
            read(assistant, "openai-api", 12);
            read(nightly, "github-packages", 4);
            read(nightly, "github-release", 2);
            read(bot, "github-release", 5);

            // A keyless trust policy for GitHub Actions on the platform-ci identity.
            OrganizationUser platformCi = orgs.identities(org.id()).stream()
                    .filter(u -> "platform-ci".equals(u.name())).findFirst().orElseThrow();
            trust.save(admin, null, new WorkloadIdentityService.Input("deploy-from-main",
                    "https://token.actions.githubusercontent.com", BASE,
                    Map.of("repository", "example-org/api", "ref", "refs/heads/main"), platformCi.id(),
                    Set.of(release.id(), datadog.id()), 15L, true));
            github.put("ghp_platform_ci_release_example", new GitHubToken("example-deploy-bot", "repo, write:packages", in90));
            credentials.submit(admin, platformCi.id(), release.id(), SecretValue.of("ghp_platform_ci_release_example"));
            credentials.submit(admin, platformCi.id(), datadog.id(), SecretValue.of("dd-example-alice-datadog"));
            jobs.runDue();

            // Teams from the identity provider's groups, each with shared credentials its team admin manages.
            teams.saveRule(admin, true, null, "team-");
            alice = signIn(alice, "team-platform");
            ben = signIn(ben, "team-platform", "team-payments");
            priya = signIn(priya, "team-payments");
            admin = signIn(admin, "credroster-admins");
            UUID platform = team(admin, "team-platform").team().userId();
            UUID payments = team(admin, "team-payments").team().userId();
            teams.rename(admin, platform, "Platform");
            teams.rename(admin, payments, "Payments");
            teams.assignAdmin(admin, platform, alice.user().id());
            teams.assignAdmin(admin, payments, priya.user().id());
            alice = again(alice);
            priya = again(priya);
            github.put("ghp_platform_deploy_example", new GitHubToken("example-platform-bot", "repo, write:packages", in90));
            github.put("ghp_platform_packages_example", new GitHubToken("example-platform-bot", "read:packages", in30));
            apiKeys.add("dd-example-platform-datadog");
            apiKeys.add("sk-example-payments-openai");
            credentials.submit(alice, platform, release.id(), SecretValue.of("ghp_platform_deploy_example"));
            credentials.submit(alice, platform, packages.id(), SecretValue.of("ghp_platform_packages_example"));
            credentials.submit(alice, platform, datadog.id(), SecretValue.of("dd-example-platform-datadog"));
            credentials.submit(priya, payments, openai.id(), SecretValue.of("sk-example-payments-openai"));
            jobs.runDue();

            reviews.start(admin, new AccessReviewService.StartInput("Q4 access review", AccessReview.Scope.ALL, null,
                    Instant.now().plus(Duration.ofDays(14)), AccessReview.DeadlineAction.FLAG));

            System.out.println("SHOWCASE READY " + BASE);
            Thread.sleep(Duration.ofMinutes(Long.parseLong(System.getProperty("showcase"))).toMillis());
        } finally {
            fake.stop(0);
        }
    }
}
