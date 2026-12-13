package dev.credroster.web.api;

import dev.credroster.job.JobRunner;
import dev.credroster.support.ApiTestSupport;
import dev.credroster.support.FakeIssuer;
import dev.credroster.support.FakeSource;
import io.micronaut.context.annotation.Property;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.MutableHttpRequest;
import io.micronaut.test.extensions.junit5.annotation.MicronautTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A workload reads a credential by presenting its own OIDC token on the call itself: no stored secret, and nothing is
 * issued in exchange. Anything that does not match a trust policy is refused.
 */
@MicronautTest(transactional = false)
@Property(name = "credroster.default-org.admins", value = "wl-admin@example.com")
class WorkloadIdentityApiTest extends ApiTestSupport {

    static final String ADMIN = "wl-admin@example.com";
    static final String AUDIENCE = "https://credroster.example.com";
    static FakeSource service;
    static FakeIssuer stranger;
    /** Each test gets its own issuer, so policies from other tests never match its tokens. */
    FakeIssuer github;

    @Inject JobRunner jobs;
    @Inject dev.credroster.exchange.ExchangeTokenRepository tokenRows;

    String specId;
    String specKey;
    String botId;

    @BeforeAll
    static void start() throws Exception {
        service = new FakeSource();
        service.accept("wl-deploy-key");
        stranger = new FakeIssuer();
    }

    @AfterAll
    static void stop() {
        service.close();
        stranger.close();
    }

    @org.junit.jupiter.api.BeforeEach
    void issuer() throws Exception {
        github = new FakeIssuer();
    }

    @org.junit.jupiter.api.AfterEach
    void closeIssuer() {
        github.close();
    }

    /** A shared identity "ci-bot" holding a deploy key, and a policy trusting acme/api's main branch. */
    String setUp(String policyName) {
        json(put("/api/admin/settings/secret-store", Map.of("mode", "MEMORY"), ADMIN, null));
        json(put("/api/admin/sources/apikey", Map.of("settings", Map.of("probeUrl", service.probeUrl())), ADMIN,
                null));
        Map<String, Object> spec = json(post("/api/specs", Map.of("name", unique("Deploy key "), "source",
                "apikey", "scopes", List.of(), "allowUnverified", true), ADMIN, null));
        specId = (String) spec.get("id");
        specKey = (String) spec.get("key");
        botId = (String) json(post("/api/admin/identities", Map.of("name", unique("ci-bot-")), ADMIN, null))
                .get("id");
        json(post("/api/credentials", Map.of("specId", specId, "value", "wl-deploy-key", "as", botId), ADMIN, null));
        jobs.runDue();
        return (String) json(post("/api/admin/workloads", policy(policyName, Map.of("repository", "acme/api",
                "ref", "refs/heads/*")), ADMIN, null)).get("id");
    }

    Map<String, Object> policy(String name, Map<String, String> claims) {
        Map<String, Object> p = new HashMap<>();
        p.put("name", name);
        p.put("issuer", github.url());
        p.put("audience", AUDIENCE);
        p.put("claims", claims);
        p.put("userId", botId);
        p.put("specIds", List.of(specId));
        p.put("maxTokenAgeMinutes", null);
        p.put("enabled", true);
        return p;
    }

    static Map<String, Object> actionsClaims(String repository, String ref) {
        return Map.of("repository", repository, "ref", ref, "sub", "repo:" + repository + ":ref:" + ref);
    }

    /** The call a workload makes: its platform's token as the bearer, on the credential itself. */
    MutableHttpRequest<?> read(String oidc) {
        return HttpRequest.GET("/api/v1/credentials/" + specKey).bearerAuth(oidc);
    }

    String main() {
        return github.token(AUDIENCE, actionsClaims("acme/api", "refs/heads/main"), Duration.ofMinutes(5));
    }

    /** What the identity's dependency map shows for the spec. */
    List<Map<String, Object>> dependents() {
        return jsonList(get("/api/credentials/usage?as=" + botId, ADMIN, null)).stream()
                .filter(u -> specKey.equals(u.get("specKey"))).findFirst().map(u ->
                        (List<Map<String, Object>>) u.get("dependents")).orElse(List.of());
    }

    @Test
    void aWorkloadReadsACredentialWithItsOwnTokenAndNothingIsIssued() {
        String name = unique("api-main-");
        setUp(name);
        long tokensBefore = tokenRows.count();

        Map<?, ?> value = http.toBlocking().retrieve(read(main()), Map.class);
        assertEquals("wl-deploy-key", value.get("value"));
        assertEquals(specKey, value.get("specKey"));

        // The list works the same way, and says what this workload may read.
        List<Map<String, Object>> list = jsonList(HttpRequest.GET("/api/v1/credentials").bearerAuth(main()));
        assertEquals(1, list.size());
        assertEquals(specKey, list.get(0).get("key"));

        assertEquals(tokensBefore, tokenRows.count(), "no exchange token was issued");
        assertTrue(auditEntries(get("/api/admin/audit?limit=500", ADMIN, null)).stream()
                .anyMatch(e -> "CREDENTIAL_READ".equals(e.get("action"))
                        && ("workload: " + name).equals(e.get("detail"))), "the read is audited against the policy");
    }

    @Test
    void theExchangeRouteIsGone() {
        setUp(unique("api-main-"));
        String oidc = main();
        assertEquals(HttpStatus.UNAUTHORIZED, status(HttpRequest.POST("/api/v1/token", Map.of("token", oidc))),
                "no route issues a token for an OIDC token any more");
        HttpResponse<String> even = raw(HttpRequest.POST("/api/v1/token", Map.of("token", oidc)).bearerAuth(oidc));
        assertTrue(even.getStatus().getCode() >= 400, "even with the token as the bearer: " + even.getStatus());
        assertTrue(even.body() == null || !even.body().contains("access_token"), "nothing is issued");
    }

    @Test
    void tokensThatDoNotMatchOrCannotBeTrustedAreRefused() {
        setUp(unique("api-main-"));
        assertEquals(HttpStatus.FORBIDDEN, status(read(github.token(AUDIENCE,
                actionsClaims("someone/else", "refs/heads/main"), Duration.ofMinutes(5)))), "another repository");
        assertEquals(HttpStatus.FORBIDDEN, status(read(github.token(AUDIENCE,
                actionsClaims("acme/api", "refs/tags/v1"), Duration.ofMinutes(5)))), "a tag, not a branch");
        assertEquals(HttpStatus.FORBIDDEN, status(read(github.token("https://other.example",
                actionsClaims("acme/api", "refs/heads/main"), Duration.ofMinutes(5)))), "another audience");
        assertEquals(HttpStatus.UNAUTHORIZED, status(read(github.token(AUDIENCE,
                actionsClaims("acme/api", "refs/heads/main"), Duration.ofMinutes(-5)))), "expired");
        assertEquals(HttpStatus.UNAUTHORIZED, status(read(github.forgedToken(AUDIENCE,
                actionsClaims("acme/api", "refs/heads/main")))), "signed with someone else's key");
        assertEquals(HttpStatus.UNAUTHORIZED, status(read(stranger.token(AUDIENCE,
                actionsClaims("acme/api", "refs/heads/main"), Duration.ofMinutes(5)))), "an issuer nobody trusts");
        assertEquals(HttpStatus.UNAUTHORIZED, status(read("not-a-jwt")), "not a token of either kind");
        assertEquals(HttpStatus.UNAUTHORIZED, status(HttpRequest.GET("/api/v1/credentials/" + specKey)), "no token");
        assertEquals(HttpStatus.UNAUTHORIZED, status(read("cst_not-a-real-token")), "an unknown exchange token");

        // A trusted issuer's token that no policy accepts is audited, with its subject and the reason.
        assertTrue(auditEntries(get("/api/admin/audit?limit=500", ADMIN, null)).stream()
                .anyMatch(e -> "CREDENTIAL_READ_REFUSED".equals(e.get("action"))
                        && String.valueOf(e.get("detail")).contains("someone/else")
                        && String.valueOf(e.get("detail")).contains("no trust policy matches")),
                "the refused workload read is audited");
    }

    @Test
    void aTokenIsOnlyEverTheKindItsShapeSays() {
        setUp(unique("api-main-"));
        // A cst_ value is never tried as a JWT, and a JWT is never looked up as an exchange token.
        assertEquals(HttpStatus.UNAUTHORIZED, status(read("cst_" + main())));
        assertEquals(HttpStatus.OK, status(read(main())));
    }

    @Test
    void anExchangeTokenStillWorksForAnApplicationWithoutAPlatformIdentity() {
        setUp(unique("api-main-"));
        String created = (String) json(post("/api/tokens", Map.of("application", "billing", "specIds",
                List.of(specId), "hours", 1, "as", botId), ADMIN, null)).get("value");
        Map<?, ?> value = http.toBlocking().retrieve(read(created), Map.class);
        assertEquals("wl-deploy-key", value.get("value"));
    }

    @Test
    void aPolicyMustNameSpecificClaims() {
        setUp(unique("p-"));
        assertEquals(HttpStatus.BAD_REQUEST, status(post("/api/admin/workloads", policy(unique("open-"), Map.of()),
                ADMIN, null)));
        assertEquals(HttpStatus.BAD_REQUEST, status(post("/api/admin/workloads", policy(unique("star-"),
                Map.of("repository", "*")), ADMIN, null)));
        Map<String, Object> person = policy(unique("person-"), Map.of("repository", "acme/api"));
        json(get("/api/context", "someone@example.com", null));
        person.put("userId", jsonList(get("/api/admin/users", ADMIN, null)).stream()
                .filter(u -> "someone@example.com".equals(u.get("email"))).findFirst().orElseThrow().get("id"));
        assertEquals(HttpStatus.BAD_REQUEST, status(post("/api/admin/workloads", person, ADMIN, null)),
                "workloads act as shared identities, not people");
        assertEquals(HttpStatus.FORBIDDEN, status(post("/api/admin/workloads", policy(unique("x-"),
                Map.of("repository", "acme/api")), "member@example.com", null)));
    }

    @Test
    void severalMatchingPoliciesMustBeChosenBetween() {
        String first = unique("first-");
        setUp(first);
        String second = unique("second-");
        json(post("/api/admin/workloads", policy(second, Map.of("repository", "acme/*", "ref", "refs/heads/main")), ADMIN, null));
        String oidc = main();

        HttpResponse<String> ambiguous = raw(read(oidc));
        assertEquals(HttpStatus.CONFLICT, ambiguous.getStatus());
        assertTrue(ambiguous.body().contains(first) && ambiguous.body().contains(second), ambiguous.body());
        assertEquals(HttpStatus.OK, status(HttpRequest.GET("/api/v1/credentials/" + specKey + "?policy=" + second)
                .bearerAuth(oidc)));
        assertEquals(HttpStatus.FORBIDDEN, status(HttpRequest.GET("/api/v1/credentials/" + specKey
                + "?policy=no-such-policy").bearerAuth(oidc)), "a name that matches nothing");
    }

    @Test
    void disablingAPolicyOrDeactivatingItsIdentityStopsTheNextRead() {
        String policyId = setUp(unique("api-main-"));
        String oidc = main();
        assertEquals(HttpStatus.OK, status(read(oidc)));

        Map<String, Object> disabled = policy("ignored", Map.of("repository", "acme/api", "ref", "refs/heads/*"));
        disabled.put("name", ((Map<?, ?>) jsonList(get("/api/admin/workloads", ADMIN, null)).stream()
                .filter(p -> policyId.equals(p.get("id"))).findFirst().orElseThrow()).get("name"));
        disabled.put("enabled", false);
        json(put("/api/admin/workloads/" + policyId, disabled, ADMIN, null));
        assertEquals(HttpStatus.UNAUTHORIZED, status(read(oidc)),
                "the token that worked a moment ago is refused at once: nothing was issued that could outlive the policy");

        disabled.put("enabled", true);
        json(put("/api/admin/workloads/" + policyId, disabled, ADMIN, null));
        assertEquals(HttpStatus.OK, status(read(oidc)));

        json(post("/api/admin/users/" + botId + "/status", Map.of("status", "DEACTIVATED"), ADMIN, null));
        HttpResponse<String> off = raw(read(oidc));
        assertEquals(HttpStatus.FORBIDDEN, off.getStatus());
        assertTrue(off.body().contains("user is deactivated"), off.body());
    }

    @Test
    void aWorkloadReadsOnlyWhatItsPolicyCoversAndOnlyWhatExists() {
        setUp(unique("api-main-"));
        // A spec the policy does not cover, and one it covers but the identity holds no credential for.
        Map<String, Object> notCovered = json(post("/api/specs", Map.of("name", unique("Other "), "source", "apikey",
                "scopes", List.of(), "allowUnverified", true), ADMIN, null));
        Map<String, Object> empty = json(post("/api/specs", Map.of("name", unique("Empty "), "source", "apikey",
                "scopes", List.of(), "allowUnverified", true), ADMIN, null));
        String policyId = (String) jsonList(get("/api/admin/workloads", ADMIN, null)).stream()
                .filter(p -> botId.equals(p.get("userId"))).findFirst().orElseThrow().get("id");
        Map<String, Object> wider = policy(String.valueOf(jsonList(get("/api/admin/workloads", ADMIN, null)).stream()
                .filter(p -> policyId.equals(p.get("id"))).findFirst().orElseThrow().get("name")),
                Map.of("repository", "acme/api", "ref", "refs/heads/*"));
        wider.put("specIds", List.of(specId, empty.get("id")));
        json(put("/api/admin/workloads/" + policyId, wider, ADMIN, null));

        String oidc = main();
        assertEquals(HttpStatus.FORBIDDEN, status(HttpRequest.GET("/api/v1/credentials/" + notCovered.get("key"))
                .bearerAuth(oidc)));
        assertEquals(HttpStatus.NOT_FOUND, status(HttpRequest.GET("/api/v1/credentials/" + empty.get("key"))
                .bearerAuth(oidc)));
        List<Map<String, Object>> listed = jsonList(HttpRequest.GET("/api/v1/credentials").bearerAuth(oidc));
        assertEquals(2, listed.size(), "only what the policy covers is listed");
    }

    @Test
    void aMaximumTokenAgeRefusesOlderTokensAndTokensWithoutAnIssueTime() {
        String name = unique("aged-");
        String policyId = setUp(name);
        Map<String, Object> aged = policy(name, Map.of("repository", "acme/api", "ref", "refs/heads/*"));
        aged.put("maxTokenAgeMinutes", 10);
        json(put("/api/admin/workloads/" + policyId, aged, ADMIN, null));

        assertEquals(HttpStatus.OK, status(read(main())), "a fresh token");

        Map<String, Object> old = new HashMap<>(actionsClaims("acme/api", "refs/heads/main"));
        old.put("iat", Date.from(Instant.now().minus(Duration.ofMinutes(30))));
        HttpResponse<String> tooOld = raw(read(github.token(AUDIENCE, old, Duration.ofMinutes(60))));
        assertEquals(HttpStatus.FORBIDDEN, tooOld.getStatus());
        assertTrue(tooOld.body().contains("older than the matching trust policy allows"), tooOld.body());
        assertTrue(tooOld.body().contains("10 minutes"), tooOld.body());

        Map<String, Object> noIat = new HashMap<>(actionsClaims("acme/api", "refs/heads/main"));
        noIat.put("iat", null);
        assertEquals(HttpStatus.FORBIDDEN, status(read(github.token(AUDIENCE, noIat, Duration.ofMinutes(5)))),
                "no issue time, so its age cannot be known");

        // Without a limit the same old token is fine.
        aged.put("maxTokenAgeMinutes", null);
        json(put("/api/admin/workloads/" + policyId, aged, ADMIN, null));
        assertEquals(HttpStatus.OK, status(read(github.token(AUDIENCE, old, Duration.ofMinutes(60)))));

        for (Object bad : new Object[] {0, 1441, -5}) {
            aged.put("maxTokenAgeMinutes", bad);
            assertEquals(HttpStatus.BAD_REQUEST, status(put("/api/admin/workloads/" + policyId, aged, ADMIN, null)),
                    String.valueOf(bad));
        }
    }

    @Test
    void aPerIdentityAudienceKeepsDifferentIdentitiesPoliciesApart() {
        String nameA = unique("a-");
        String policyAId = setUp(nameA); // identity A = botId, holding the deploy key
        // Give A's policy its own audience; a second identity gets an identically-claimed policy with its own audience.
        String aAud = AUDIENCE + "/w/" + botId;
        Map<String, Object> aPolicy = policy(nameA, Map.of("repository", "acme/api", "ref", "refs/heads/*"));
        aPolicy.put("audience", aAud);
        json(put("/api/admin/workloads/" + policyAId, aPolicy, ADMIN, null));

        String bId = (String) json(post("/api/admin/identities", Map.of("name", unique("b-")), ADMIN, null)).get("id");
        String bAud = AUDIENCE + "/w/" + bId;
        Map<String, Object> bPolicy = policy(unique("b-pol-"), Map.of("repository", "acme/api", "ref", "refs/heads/*"));
        bPolicy.put("audience", bAud);
        bPolicy.put("userId", bId);
        json(post("/api/admin/workloads", bPolicy, ADMIN, null));

        // A token for A's audience matches only A's policy: with a shared (base-URL) audience these identical claims
        // would be an ambiguous 409, but the per-identity audience narrows to A alone.
        assertEquals(HttpStatus.OK, status(read(github.token(aAud,
                actionsClaims("acme/api", "refs/heads/main"), Duration.ofMinutes(5)))));
        // Claims that no policy of A allows are refused; B's identical policy is never considered, because its audience
        // is not the one the token carries.
        assertEquals(HttpStatus.FORBIDDEN, status(read(github.token(aAud,
                actionsClaims("acme/other", "refs/heads/main"), Duration.ofMinutes(5)))));
    }

    @Test
    void savingAPolicyWarnsWhenItOverlapsAnother() {
        String first = unique("first-");
        setUp(first); // claims repository=acme/api, ref=refs/heads/*
        // A subset of the first (one branch of the same repo), same identity and audience: a token could match both.
        Map<String, Object> second = policy(unique("second-"), Map.of("repository", "acme/api", "ref", "refs/heads/main"));
        assertTrue(((List<?>) json(post("/api/admin/workloads", second, ADMIN, null)).get("overlaps")).contains(first));
        // A different repository cannot match the same token, so it is not flagged.
        Map<String, Object> other = policy(unique("other-"), Map.of("repository", "acme/web"));
        assertTrue(((List<?>) json(post("/api/admin/workloads", other, ADMIN, null)).get("overlaps")).isEmpty());
    }

    @Test
    void theListReportsOverlapsForEveryPolicyNotJustTheOneBeingSaved() {
        String first = unique("first-");
        setUp(first); // claims repository=acme/api, ref=refs/heads/*
        String second = unique("second-");
        json(post("/api/admin/workloads", policy(second, Map.of("repository", "acme/api", "ref", "refs/heads/main")), ADMIN, null));
        List<Map<String, Object>> rows = jsonList(get("/api/admin/workloads", ADMIN, null));
        Map<String, Object> firstRow = rows.stream().filter(r -> first.equals(r.get("name"))).findFirst().orElseThrow();
        Map<String, Object> secondRow = rows.stream().filter(r -> second.equals(r.get("name"))).findFirst().orElseThrow();
        // Saving the first predated the second, so only the list (not the save) can show the first's overlap.
        assertTrue(((List<?>) firstRow.get("overlaps")).contains(second));
        assertTrue(((List<?>) secondRow.get("overlaps")).contains(first));
    }

    @Test
    void anIdentityCanBeCreatedWithACallerSuppliedId() {
        String id = java.util.UUID.randomUUID().toString();
        assertEquals(id, json(post("/api/admin/identities", Map.of("id", id, "name", unique("given-")), ADMIN, null))
                .get("id"));
    }

    @Test
    void workloadReadsShowInTheDependencyMapAgainstTheirPolicy() {
        String name = unique("api-main-");
        String policyId = setUp(name);
        Map<String, Object> before = dependents().get(0);
        assertEquals("WORKLOAD", before.get("kind"));
        assertEquals(policyId, before.get("id"));
        assertEquals("workload: " + name, before.get("application"));
        assertEquals("ACTIVE", before.get("status"));
        assertEquals(0, ((Number) before.get("recentReads")).intValue());
        assertEquals(null, before.get("expiry"), "a workload has no expiry of its own");

        assertEquals(HttpStatus.OK, status(read(main())));
        assertEquals(HttpStatus.OK, status(read(main())));
        Map<String, Object> after = dependents().get(0);
        assertEquals(2, ((Number) after.get("recentReads")).intValue());
        assertTrue(after.get("lastReadAt") != null);

        Map<String, Object> disabled = policy(name, Map.of("repository", "acme/api", "ref", "refs/heads/*"));
        disabled.put("enabled", false);
        json(put("/api/admin/workloads/" + policyId, disabled, ADMIN, null));
        assertEquals("DISABLED", dependents().get(0).get("status"));
    }
}
