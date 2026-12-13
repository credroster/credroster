package dev.credroster.web.api;

import dev.credroster.job.JobRunner;
import dev.credroster.org.Organization;
import dev.credroster.org.OrganizationService;
import dev.credroster.support.FakeSource;
import dev.credroster.support.TestAuthenticationFetcher;
import dev.credroster.support.TestOrganizations;
import dev.credroster.support.TestOrganizationResolver;
import io.micronaut.core.type.Argument;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.MutableHttpRequest;
import io.micronaut.http.client.HttpClient;
import io.micronaut.http.client.annotation.Client;
import io.micronaut.http.client.exceptions.HttpClientResponseException;
import io.micronaut.test.extensions.junit5.annotation.MicronautTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The JSON API behind the single-page app, called as signed-in test users. */
@MicronautTest(transactional = false)
class UiApiTest {

    static final String ORG_HEADER = TestOrganizationResolver.HEADER;

    static FakeSource source;

    @Inject OrganizationService orgs;
    @Inject TestOrganizations testOrgs;
    @Inject JobRunner jobs;
    @Inject @Client("/") HttpClient http;

    @BeforeAll
    static void startSource() throws Exception {
        source = new FakeSource();
        source.accept("api-key-1");
    }

    @AfterAll
    static void stopSource() {
        source.close();
    }

    // ---- helpers ----

    String unique(String prefix) {
        return prefix + UUID.randomUUID().toString().substring(0, 8);
    }

    MutableHttpRequest<?> get(String path, String user, String orgCode) {
        return as(HttpRequest.GET(path), user, orgCode, false);
    }

    MutableHttpRequest<?> send(MutableHttpRequest<Object> request, String user, String orgCode) {
        return as(request, user, orgCode, true);
    }

    MutableHttpRequest<?> post(String path, Object body, String user, String orgCode) {
        return send(HttpRequest.POST(path, body), user, orgCode);
    }

    MutableHttpRequest<?> put(String path, Object body, String user, String orgCode) {
        return send(HttpRequest.PUT(path, body), user, orgCode);
    }

    private MutableHttpRequest<?> as(MutableHttpRequest<?> request, String user, String orgCode, boolean mutating) {
        if (user != null) {
            request = request.header(TestAuthenticationFetcher.HEADER, user);
        }
        if (orgCode != null) {
            request = request.header(ORG_HEADER, orgCode);
        }
        return mutating ? request.header("X-Requested-With", "credroster") : request;
    }

    @SuppressWarnings("unchecked")
    Map<String, Object> json(MutableHttpRequest<?> request) {
        return http.toBlocking().retrieve(request, Map.class);
    }

    @SuppressWarnings("unchecked")
    List<Map<String, Object>> auditEntries(MutableHttpRequest<?> request) {
        return (List<Map<String, Object>>) http.toBlocking().retrieve(request, Map.class).get("entries");
    }

    @SuppressWarnings("unchecked")
    List<Map<String, Object>> jsonList(MutableHttpRequest<?> request) {
        return (List<Map<String, Object>>) (List<?>) http.toBlocking().retrieve(request, Argument.listOf(Map.class));
    }

    HttpResponse<String> raw(MutableHttpRequest<?> request) {
        try {
            return http.toBlocking().exchange(request, String.class);
        } catch (HttpClientResponseException e) {
            @SuppressWarnings("unchecked")
            HttpResponse<String> response = (HttpResponse<String>) (HttpResponse<?>) e.getResponse();
            return response;
        }
    }

    HttpStatus status(MutableHttpRequest<?> request) {
        return raw(request).getStatus();
    }

    /** An organization whose creator is its admin. Returns its code. */
    Organization organization(String adminEmail) {
        return testOrgs.withAdmin(adminEmail);
    }

    // ---- session and login ----

    @Test
    void signedOutSessionIsAnonymous() {
        Map<String, Object> session = json(get("/api/session", null, null));
        assertEquals(false, session.get("authenticated"));
        assertEquals("/oauth/login/oidc", session.get("oidcLoginPath"));
    }

    @Test
    void signedInSessionNamesThePerson() {
        String email = unique("new") + "@example.net";
        Map<String, Object> session = json(get("/api/session", email, null));
        assertEquals(true, session.get("authenticated"));
        assertEquals(email, ((Map<?, ?>) session.get("user")).get("email"));
    }

    // ---- organizations (tests select one with a test-only header) ----

    @Test
    void theHeaderSelectsWhichOrganizationARequestIsFor() {
        String email = unique("both") + "@example.net";
        Organization first = organization(email);
        Organization second = organization(email);

        assertEquals(first.code(), json(get("/api/context", email, first.code())).get("orgCode"));
        assertEquals(second.code(), json(get("/api/context", email, second.code())).get("orgCode"));
        assertEquals(second.name(), json(get("/api/context", email, second.code())).get("orgName"));
    }

    @Test
    void aCallWithoutTheHeaderIsForTheDefaultOrganization() {
        String email = unique("nohdr") + "@example.net";
        organization(email);
        Map<String, Object> context = json(get("/api/context", email, null));
        assertEquals("default", context.get("orgCode"));
    }

    @Test
    void theContextNamesTheVersionAndTheSource() {
        String email = unique("about") + "@example.net";
        Organization org = organization(email);
        Map<String, Object> context = json(get("/api/context", email, org.code()));
        assertEquals("https://github.com/credroster/credroster", context.get("sourceUrl"));
        assertFalse(((String) context.get("version")).isBlank());
    }

    @Test
    void theOldOrganizationHeaderIsIgnored() {
        String email = unique("old") + "@example.net";
        Organization org = organization(email);
        MutableHttpRequest<?> request = HttpRequest.GET("/api/context")
                .header(TestAuthenticationFetcher.HEADER, email).header("X-Organization", org.code());
        assertEquals("default", json(request).get("orgCode"));
    }

    @Test
    void unknownCodesAndOrganizationsYouCannotEnterAreRefusedIdentically() {
        Organization org = organization(unique("owner") + "@example.net");
        String stranger = unique("stranger") + "@example.net";

        HttpResponse<String> existing = raw(get("/api/context", stranger, org.code()));
        HttpResponse<String> missing = raw(get("/api/context", stranger, "no-such-org"));
        assertEquals(HttpStatus.FORBIDDEN, existing.getStatus());
        assertEquals(HttpStatus.FORBIDDEN, missing.getStatus());
        assertEquals(existing.body(), missing.body(), "the header cannot be used to find out which organizations exist");
        assertFalse(existing.body().contains(org.name()));
    }

    @Test
    void theHeaderOnlySelectsMembershipIsStillChecked() {
        Organization secret = organization(unique("owner") + "@example.net");
        String member = unique("member") + "@example.net";
        Organization own = organization(member);

        assertEquals(HttpStatus.OK, status(get("/api/credentials", member, own.code())));
        assertEquals(HttpStatus.FORBIDDEN, status(get("/api/credentials", member, secret.code())));
        assertEquals(HttpStatus.FORBIDDEN, status(get("/api/admin/users", member, secret.code())));
    }

    @Test
    void anOrganizationWithADomainLetsMatchingEmailsJoinAndNobodyElse() {
        Organization org = orgs.create("Acme", unique("ac"), "acme.test", null);
        String insider = unique("insider") + "@acme.test";
        String outsider = unique("outsider") + "@other.test";

        assertEquals(HttpStatus.OK, status(get("/api/context", insider, org.code())));
        assertEquals(HttpStatus.FORBIDDEN, status(get("/api/context", outsider, org.code())));
        assertEquals(HttpStatus.FORBIDDEN, status(get("/api/context", unique("x") + "@acme.test.evil.org",
                org.code())));
    }

    // ---- protection ----

    @Test
    void protectedCallsNeedSignIn() {
        assertEquals(HttpStatus.UNAUTHORIZED, status(get("/api/credentials", null, null)));
        assertEquals(HttpStatus.UNAUTHORIZED, status(get("/api/admin/users", null, null)));
    }

    @Test
    void stateChangingCallsNeedTheCsrfHeaderAndASameOrigin() {
        String email = unique("csrf") + "@example.net";
        Organization org = organization(email);
        Map<String, String> body = Map.of("name", "bot");

        MutableHttpRequest<?> noHeader = as(HttpRequest.POST("/api/admin/identities", body), email,
                org.code(), false);
        assertEquals(HttpStatus.FORBIDDEN, status(noHeader));

        MutableHttpRequest<?> crossSite = post("/api/admin/identities", body, email, org.code())
                .header("Origin", "https://evil.example.org");
        assertEquals(HttpStatus.FORBIDDEN, status(crossSite));

        assertEquals(HttpStatus.CREATED, status(post("/api/admin/identities", body, email, org.code())));
    }

    @Test
    void responsesAreNotCached() {
        assertEquals("no-store", raw(get("/api/session", null, null)).getHeaders().get("Cache-Control"));
    }

    @Test
    void membersCannotUseAdminCalls() {
        String owner = unique("owner") + "@example.net";
        Organization org = organization(owner);
        String member = unique("member") + "@example.net";
        json(post("/api/admin/users/person", Map.of("email", member, "admin", false), owner, org.code()));

        assertEquals(HttpStatus.OK, status(get("/api/credentials", member, org.code())));
        for (String path : new String[]{"/api/admin/users", "/api/admin/sources", "/api/admin/settings",
                "/api/admin/audit"}) {
            assertEquals(HttpStatus.FORBIDDEN, status(get(path, member, org.code())), path);
        }
        assertEquals(HttpStatus.FORBIDDEN, status(post("/api/specs", Map.of("name", "x", "source", "apikey",
                "allowUnverified", true), member, org.code())));
    }

    @Test
    void peopleNotInTheOrganizationAreRefused() {
        Organization org = organization(unique("owner") + "@example.net");
        String stranger = unique("stranger") + "@example.net";
        assertEquals(HttpStatus.FORBIDDEN, status(get("/api/credentials", stranger, org.code())));
        assertEquals(HttpStatus.FORBIDDEN, status(get("/api/context", stranger, org.code())));
    }

    // ---- the credential flow ----

    /** An organization with a configured source, a spec, an admin and a member. */
    record Setup(Organization org, String admin, String member, String specId) {
    }

    Setup setup() {
        String admin = unique("admin") + "@example.net";
        Organization org = organization(admin);
        String member = unique("member") + "@example.net";
        json(post("/api/admin/users/person", Map.of("email", member, "admin", false), admin, org.code()));
        json(put("/api/admin/sources/apikey", Map.of("settings", Map.of("probeUrl", source.probeUrl())),
                admin, org.code()));
        json(put("/api/admin/settings/secret-store", Map.of("mode", "MEMORY"), admin, org.code()));
        json(put("/api/admin/settings/tokens", Map.of("maxHours", 48, "defaultHours", 24), admin, org.code()));
        Map<String, Object> spec = json(post("/api/specs", Map.of("name", "deploy-key", "source", "apikey",
                "description", "Deploys", "instructions", "Ask platform.", "scopes", List.of(),
                "allowUnverified", true), admin, org.code()));
        return new Setup(org, admin, member, (String) spec.get("id"));
    }

    @Test
    void specsAndGuidesAreReadableByMembers() {
        Setup s = setup();
        List<Map<String, Object>> specs = jsonList(get("/api/specs", s.member(), s.org().code()));
        assertEquals(1, specs.size());
        assertEquals("deploy-key", specs.get(0).get("name"));

        Map<String, Object> guide = json(get("/api/specs/" + s.specId() + "/guide", s.member(), s.org().code()));
        List<?> steps = (List<?>) guide.get("steps");
        assertEquals("text", ((Map<?, ?>) steps.get(0)).get("kind"));
        assertEquals("Ask platform.", ((Map<?, ?>) steps.get(0)).get("text"));
        // Shown once, not again by the guide endpoint.
        assertEquals(1, steps.stream().filter(step -> "Ask platform.".equals(((Map<?, ?>) step).get("text"))).count());
    }

    @Test
    void aGitSourceGuideStartsWithTheSpecInstructions() {
        Setup s = setup();
        Map<String, Object> spec = json(post("/api/specs", Map.of("name", "packages", "source", "forgejo",
                "description", "Read packages", "instructions", "Use the platform-bot account.",
                "scopes", List.of("read:package", "read:user"), "allowUnverified", false), s.admin(), s.org().code()));
        Map<String, Object> guide = json(get("/api/specs/" + spec.get("id") + "/guide", s.member(), s.org().code()));
        List<?> steps = (List<?>) guide.get("steps");
        assertEquals("Use the platform-bot account.", ((Map<?, ?>) steps.get(0)).get("text"));
        assertTrue(steps.size() > 1, "the source's own steps follow");
    }

    @Test
    void aMemberSubmitsRevealsAndRevokesACredential() {
        Setup s = setup();
        String code = s.org().code();

        HttpResponse<Map> created = http.toBlocking().exchange(post("/api/credentials",
                Map.of("specId", s.specId(), "value", "api-key-1"), s.member(), code), Map.class);
        assertEquals(HttpStatus.CREATED, created.getStatus());
        assertEquals("PENDING", created.body().get("state"));
        assertEquals(true, created.body().get("pending"));
        String id = (String) created.body().get("id");

        jobs.runDue();
        Map<String, Object> active = json(get("/api/credentials/" + id, s.member(), code));
        assertEquals("ACTIVE", active.get("state"));
        assertEquals("ATTESTED", active.get("verification"));
        assertTrue(active.get("lastValidatedAt").toString().contains("T"), "timestamps are ISO-8601");

        assertEquals("api-key-1", json(post("/api/credentials/" + id + "/reveal", Map.of(), s.member(), code))
                .get("value"));
        assertEquals(HttpStatus.NOT_FOUND, status(post("/api/credentials/" + id + "/reveal", Map.of(), s.admin(),
                code)), "admins cannot read other people's values");

        Map<String, Object> revoked = json(post("/api/credentials/" + id + "/revoke", Map.of(), s.member(), code));
        assertEquals("REVOKED", revoked.get("state"));
        assertEquals(false, revoked.get("revealable"));
    }

    @Test
    void submittingWithoutASpecIsRejected() {
        Setup s = setup();
        assertEquals(HttpStatus.BAD_REQUEST, status(post("/api/credentials", Map.of("specId", "", "value", "x"),
                s.member(), s.org().code())));
    }

    @Test
    void exchangeTokensAreCreatedShownOnceListedAndRevoked() {
        Setup s = setup();
        String code = s.org().code();

        Map<String, Object> created = json(post("/api/tokens", Map.of("application", "ci", "specIds",
                List.of(s.specId()), "hours", 2), s.member(), code));
        String value = (String) created.get("value");
        assertTrue(value.startsWith("cst_"));
        Map<?, ?> token = (Map<?, ?>) created.get("token");
        assertEquals("ACTIVE", token.get("status"));
        assertEquals(List.of("deploy-key"), token.get("specs"));

        Map<String, Object> list = json(get("/api/tokens", s.member(), code));
        assertEquals(48, ((Number) list.get("maxHours")).intValue());
        assertEquals(1, ((List<?>) list.get("tokens")).size());
        assertFalse(list.toString().contains(value), "the value is never listed again");

        // the application can use it on the machine API
        List<Map<String, Object>> viaApi = jsonList(HttpRequest.GET("/api/v1/credentials").bearerAuth(value));
        assertNotNull(viaApi);
        assertEquals("deploy-key", viaApi.get(0).get("name"));

        assertEquals(HttpStatus.NO_CONTENT, status(post("/api/tokens/" + token.get("id") + "/revoke", Map.of(),
                s.member(), code)));
        assertEquals(HttpStatus.UNAUTHORIZED, status(HttpRequest.GET("/api/v1/credentials").bearerAuth(value)));
    }

    @Test
    void tokenLifetimeIsCappedByTheOrganizationMaximum() {
        Setup s = setup();
        HttpResponse<String> tooLong = raw(post("/api/tokens", Map.of("application", "ci", "specIds",
                List.of(s.specId()), "hours", 49), s.member(), s.org().code()));
        assertEquals(HttpStatus.BAD_REQUEST, tooLong.getStatus());
        assertTrue(tooLong.body().contains("exceeds"));
    }

    // ---- identities ----

    @Test
    void adminsManageIdentitiesAndOthersCannot() {
        Setup s = setup();
        String code = s.org().code();
        Map<String, Object> bot = json(post("/api/admin/identities", Map.of("name", "ci-bot"), s.admin(),
                code));
        String botId = (String) bot.get("id");
        assertEquals(true, bot.get("active"));
        assertTrue(jsonList(get("/api/admin/users", s.admin(), code)).stream()
                .anyMatch(u -> botId.equals(u.get("id")) && Boolean.TRUE.equals(u.get("identity"))),
                "an identity is listed with the users, marked as one");

        Map<String, Object> ctx = json(get("/api/context?as=" + botId, s.admin(), code));
        assertEquals("ci-bot", ((Map<?, ?>) ctx.get("acting")).get("name"));
        assertEquals(null, json(get("/api/context", s.admin(), code)).get("acting"));

        source.accept("bot-key");
        Map<String, Object> submitted = json(post("/api/credentials", Map.of("specId", s.specId(), "value",
                "bot-key", "as", botId), s.admin(), code));
        jobs.runDue();
        List<Map<String, Object>> botCredentials = jsonList(get("/api/credentials?as=" + botId, s.admin(), code));
        assertEquals(1, botCredentials.size());
        assertEquals("ACTIVE", botCredentials.get(0).get("state"));
        assertEquals("bot-key", json(post("/api/credentials/" + submitted.get("id") + "/reveal", Map.of(),
                s.admin(), code)).get("value"));

        assertEquals(HttpStatus.FORBIDDEN, status(get("/api/credentials?as=" + botId, s.member(), code)));
        assertEquals(List.of(), jsonList(get("/api/credentials", s.admin(), code)), "own list is separate");
    }

    // ---- administration ----

    @Test
    void usersCanBeAddedPromotedAndDeactivated() {
        Setup s = setup();
        String code = s.org().code();
        List<Map<String, Object>> users = jsonList(get("/api/admin/users", s.admin(), code));
        Map<String, Object> member = users.stream().filter(u -> s.member().equals(u.get("email"))).findFirst()
                .orElseThrow();
        String memberId = (String) member.get("id");
        assertEquals(false, member.get("admin"));

        assertEquals(true, json(post("/api/admin/users/" + memberId + "/admin", Map.of("admin", true), s.admin(),
                code)).get("admin"));
        assertEquals(HttpStatus.OK, status(get("/api/admin/users", s.member(), code)));

        assertEquals("DEACTIVATED", json(post("/api/admin/users/" + memberId + "/status",
                Map.of("status", "DEACTIVATED"), s.admin(), code)).get("status"));
        assertEquals(HttpStatus.FORBIDDEN, status(get("/api/credentials", s.member(), code)));

        Map<String, Object> self = users.stream().filter(u -> s.admin().equals(u.get("email"))).findFirst()
                .orElseThrow();
        assertEquals(HttpStatus.BAD_REQUEST, status(post("/api/admin/users/" + self.get("id") + "/status",
                Map.of("status", "DEACTIVATED"), s.admin(), code)));
        assertEquals(HttpStatus.BAD_REQUEST, status(post("/api/admin/users/" + self.get("id") + "/admin",
                Map.of("admin", false), s.admin(), code)));
    }

    @Test
    void settingsSourcesAndAuditAreAvailableToAdmins() {
        Setup s = setup();
        String code = s.org().code();

        Map<String, Object> settings = json(get("/api/admin/settings", s.admin(), code));
        assertEquals("MEMORY", ((Map<?, ?>) settings.get("secretStore")).get("mode"));
        assertEquals(48, ((Number) ((Map<?, ?>) settings.get("tokens")).get("maxHours")).intValue());

        List<Map<String, Object>> sources = jsonList(get("/api/admin/sources", s.admin(), code));
        Map<String, Object> apikey = sources.stream().filter(p -> "apikey".equals(p.get("id"))).findFirst()
                .orElseThrow();
        assertEquals(source.probeUrl(), ((Map<?, ?>) apikey.get("settings")).get("probeUrl"));

        List<Map<String, Object>> audit = auditEntries(get("/api/admin/audit?limit=500", s.admin(), code));
        assertTrue(audit.stream().anyMatch(a -> "SPEC_CREATED".equals(a.get("action"))));
    }

    @Test
    void specsCannotUseUnknownScopesOrSources() {
        Setup s = setup();
        HttpResponse<String> unknown = raw(post("/api/specs", Map.of("name", "bad", "source", "nope",
                "allowUnverified", true), s.admin(), s.org().code()));
        assertEquals(HttpStatus.BAD_REQUEST, unknown.getStatus());
        assertTrue(unknown.body().contains("unknown source"));
    }
}
