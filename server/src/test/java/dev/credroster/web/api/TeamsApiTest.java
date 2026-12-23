package dev.credroster.web.api;

import dev.credroster.audit.AuditEntry;
import dev.credroster.audit.AuditService;
import dev.credroster.job.JobRunner;
import dev.credroster.org.Organization;
import dev.credroster.org.OrganizationUser;
import dev.credroster.org.Principal;
import dev.credroster.settings.OrganizationSettingsService;
import dev.credroster.source.SourceConfigService;
import dev.credroster.spec.CredentialSpec;
import dev.credroster.spec.CredentialSpecService;
import dev.credroster.support.ApiTestSupport;
import dev.credroster.support.FakeSource;
import dev.credroster.support.TestAuthenticationFetcher;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.MutableHttpRequest;
import io.micronaut.test.extensions.junit5.annotation.MicronautTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Teams (roadmap F1): made by the rule from what the identity provider sends at sign-in or over SCIM; team admins
 * assigned by global admins and only while they are in the team; shared credentials that team admins manage and
 * members only read, in the web app and from the CLI.
 */
@MicronautTest(transactional = false)
class TeamsApiTest extends ApiTestSupport {

    static final String ADMIN = "teams-admin@example.com";
    static final String BOB = "bob@example.com";
    static final String CAROL = "carol@example.com";
    static final String DAVE = "dave@example.com";
    static final String SCIM_JSON = "application/scim+json";
    // A fixed RFC 7636 verifier and its S256 challenge.
    static final String VERIFIER = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk";
    static final String CHALLENGE = "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM";

    static FakeSource source;

    @Inject OrganizationSettingsService settings;
    @Inject SourceConfigService sourceConfig;
    @Inject CredentialSpecService specs;
    @Inject JobRunner jobs;
    @Inject AuditService audit;
    @Inject io.micronaut.serde.ObjectMapper mapper;

    Organization org;
    CredentialSpec deployKey;

    @BeforeAll
    static void start() throws Exception {
        source = new FakeSource();
    }

    @AfterAll
    static void stop() {
        source.close();
    }

    @BeforeEach
    void fixture() {
        org = organization(ADMIN);
        Principal admin = new Principal(org, orgs.findPersonByEmail(org.id(), ADMIN).orElseThrow(), true);
        settings.saveSecretStore(admin, new OrganizationSettingsService.SecretStoreInput(
                OrganizationSettingsService.StoreMode.MEMORY));
        org = orgs.get(org.id());
        admin = new Principal(org, admin.user(), true);
        sourceConfig.save(admin, "apikey", null, Map.of("probeUrl", source.probeUrl()));
        deployKey = specs.create(admin, "deploy-key", "apikey", null, null, Set.of(), true, null);
        for (String email : List.of(BOB, CAROL, DAVE)) {
            orgs.addPerson(admin, email, null, false);
        }
    }

    // ---- the rule and membership from sign-in claims ----

    @Test
    void teamsComeFromTheRuleAndTheSignInClaims() {
        assertTrue(teamsOf(BOB + "|team-payments").isEmpty(), "no rule, no teams");
        assertTrue(jsonList(get("/api/teams", ADMIN, org.code())).isEmpty());

        rule(true, null, "team-");
        List<Map<String, Object>> bobs = teamsOf(BOB + "|team-payments,offline_access,/eng/team-nested");
        assertEquals(List.of("payments"), bobs.stream().map(t -> t.get("key")).toList(),
                "only values with the prefix; a nested path does not match a top-level prefix");
        assertEquals(List.of("payments"), teamsOf(CAROL + "|/team-payments").stream().map(t -> t.get("key"))
                .toList(), "a top-level group path is the same team");

        Map<String, Object> team = teamByKey("payments");
        assertEquals("team-payments", team.get("value"));
        assertEquals("SIGN_IN", team.get("source"));
        assertEquals(List.of(BOB, CAROL), jsonList(get("/api/teams/" + team.get("id") + "/members", ADMIN,
                org.code())).stream().map(m -> m.get("email")).toList());
        assertTrue(jsonList(get("/api/admin/users", ADMIN, org.code())).stream()
                .noneMatch(u -> "TEAM".equals(u.get("type"))), "teams are not people");
        assertEquals(HttpStatus.NOT_FOUND, status(get("/api/teams/" + team.get("id"), DAVE, org.code())));
        assertEquals(HttpStatus.OK, status(get("/api/teams/" + team.get("id"), CAROL + "|team-payments",
                org.code())));
        assertEquals(HttpStatus.NOT_FOUND, status(get("/api/teams/" + team.get("id"), CAROL, org.code())),
                "signed in without the group, Carol is not in the team");
        teamsOf(CAROL + "|team-payments");

        // A custom claim instead of the groups: Bob's groups no longer count, and he is recorded as having left.
        rule(true, "teams", null);
        assertEquals(List.of("platform"), teamsOf(DAVE, Map.of("teams", List.of("platform"))).stream()
                .map(t -> t.get("key")).toList());
        assertTrue(teamsOf(BOB + "|team-payments").isEmpty());
        assertEquals(List.of(CAROL), jsonList(get("/api/teams/" + team.get("id") + "/members", ADMIN,
                org.code())).stream().map(m -> m.get("email")).toList());
        assertTrue(actions(team.get("id")).contains("TEAM_CREATED"));
        assertTrue(audit.forSubject(org.id(), person(BOB).id()).stream().map(AuditEntry::action)
                .filter("TEAM_MEMBERSHIP_CHANGED"::equals).count() >= 2, "joined, then left");
    }

    // ---- shared credentials ----

    @Test
    void teamAdminsManageSharedCredentialsAndMembersOnlyReadThem() {
        rule(true, null, "team-");
        String bob = BOB + "|team-payments";
        String carol = CAROL + "|team-payments";
        teamsOf(bob);
        teamsOf(carol);
        teamsOf(DAVE);
        String teamId = (String) teamByKey("payments").get("id");

        assertEquals(HttpStatus.FORBIDDEN, status(submit(carol, teamId, "team-value")),
                "a member who is not a team admin cannot add a value");
        assertEquals(HttpStatus.BAD_REQUEST, status(post("/api/teams/" + teamId + "/admins",
                Map.of("userId", person(DAVE).id().toString()), ADMIN, org.code())), "Dave is not in the team");
        assertEquals(HttpStatus.FORBIDDEN, status(post("/api/teams/" + teamId + "/admins",
                Map.of("userId", person(BOB).id().toString()), carol, org.code())), "only global admins assign");
        assertEquals(HttpStatus.OK, status(post("/api/teams/" + teamId + "/admins",
                Map.of("userId", person(BOB).id().toString()), ADMIN, org.code())));

        source.accept("team-value");
        assertEquals(HttpStatus.CREATED, status(submit(bob, teamId, "team-value")));
        jobs.runDue();
        List<Map<String, Object>> shared = jsonList(get("/api/credentials?as=" + teamId, carol, org.code()));
        assertEquals(1, shared.size());
        assertEquals("ACTIVE", shared.getFirst().get("state"));
        String credentialId = (String) shared.getFirst().get("id");
        assertEquals("team-value", json(post("/api/credentials/" + credentialId + "/reveal", Map.of(), carol,
                org.code())).get("value"), "members read");
        assertEquals(HttpStatus.FORBIDDEN, status(post("/api/credentials/" + credentialId + "/revoke", Map.of(),
                carol, org.code())), "members do not revoke");
        assertEquals(HttpStatus.FORBIDDEN, status(post("/api/credentials/" + credentialId + "/recheck", Map.of(),
                carol, org.code())), "members do not ask for checks either");
        Map<String, Object> rechecked = json(post("/api/credentials/" + credentialId + "/recheck", Map.of(), bob,
                org.code()));
        assertEquals(true, rechecked.get("checking"), "team admins do");
        assertEquals(true, rechecked.get("recheckable"));
        jobs.runDue();
        assertEquals(false, json(get("/api/credentials/" + credentialId, bob, org.code())).get("checking"));
        assertEquals(HttpStatus.FORBIDDEN, status(get("/api/credentials?as=" + teamId, DAVE, org.code())));
        assertEquals(HttpStatus.NOT_FOUND, status(post("/api/credentials/" + credentialId + "/reveal", Map.of(),
                DAVE, org.code())));

        Map<?, ?> acting = (Map<?, ?>) json(get("/api/context?as=" + teamId, carol, org.code())).get("acting");
        assertEquals("TEAM", acting.get("kind"));
        assertEquals(false, acting.get("canManage"));
        assertEquals(true, ((Map<?, ?>) json(get("/api/context?as=" + teamId, bob, org.code())).get("acting"))
                .get("canManage"));
        assertEquals(HttpStatus.BAD_REQUEST, status(post("/api/tokens", Map.of("as", teamId, "application", "ci",
                "specIds", List.of(deployKey.id().toString()), "hours", 24), ADMIN, org.code())),
                "a team has no exchange tokens");

        List<String> teamAudit = actions(teamId);
        assertTrue(teamAudit.contains("CREDENTIAL_SUBMITTED"));
        assertTrue(teamAudit.contains("CREDENTIAL_REVEALED"));

        // Bob signs in without the group: he has left, so he is no longer its team admin, even once he is back.
        teamsOf(BOB);
        assertTrue(audit.forSubject(org.id(), person(BOB).id()).stream().map(AuditEntry::action)
                .anyMatch("TEAM_ADMIN_REMOVED"::equals));
        teamsOf(bob);
        assertEquals(HttpStatus.FORBIDDEN, status(submit(bob, teamId, "another-value")));
        assertEquals(HttpStatus.OK, status(post("/api/credentials/" + credentialId + "/revoke", Map.of(), ADMIN,
                org.code())), "global admins can always act");
    }

    @Test
    void deactivatingATeamAdminEndsTheRole() {
        rule(true, null, "team-");
        teamsOf(BOB + "|team-payments");
        String teamId = (String) teamByKey("payments").get("id");
        json(post("/api/teams/" + teamId + "/admins", Map.of("userId", person(BOB).id().toString()), ADMIN,
                org.code()));
        assertEquals(1, ((List<?>) teamByKey("payments").get("admins")).size());
        json(post("/api/admin/users/" + person(BOB).id() + "/status", Map.of("status", "DEACTIVATED"), ADMIN,
                org.code()));
        assertTrue(((List<?>) teamByKey("payments").get("admins")).isEmpty());
    }

    // ---- the CLI ----

    @Test
    void aCliSessionReadsTheTeamsSharedCredentialsByTheOwnerRule() {
        rule(true, null, "team-");
        String bob = BOB + "|team-payments,team-ops";
        String carol = CAROL + "|team-payments,team-ops";
        teamsOf(bob);
        String payments = (String) teamByKey("payments").get("id");
        String ops = (String) teamByKey("ops").get("id");
        for (String teamId : List.of(payments, ops)) {
            json(post("/api/teams/" + teamId + "/admins", Map.of("userId", person(BOB).id().toString()), ADMIN,
                    org.code()));
        }
        source.accept("pay-value");
        assertEquals(HttpStatus.CREATED, status(submit(bob, payments, "pay-value")));
        jobs.runDue();

        String token = cliSession(carol);
        Map<String, Object> read = json(HttpRequest.GET("/api/v1/credentials/deploy-key").bearerAuth(token));
        assertEquals("pay-value", read.get("value"));
        assertEquals("payments", read.get("owner"));
        List<Map<String, Object>> listed = jsonList(HttpRequest.GET("/api/v1/credentials").bearerAuth(token));
        assertEquals(1, listed.size());
        assertEquals("payments", listed.getFirst().get("owner"));
        assertEquals(List.of("payments"), listed.getFirst().get("teams"));
        assertTrue(audit.forSubject(org.id(), java.util.UUID.fromString(payments)).stream()
                .anyMatch(e -> "CREDENTIAL_READ".equals(e.action()) && person(CAROL).id().equals(e.actorId())
                        && e.data() != null && e.data().contains("payments")), "audited per reader");

        source.accept("ops-value");
        assertEquals(HttpStatus.CREATED, status(submit(bob, ops, "ops-value")));
        jobs.runDue();
        assertEquals(HttpStatus.CONFLICT, status(HttpRequest.GET("/api/v1/credentials/deploy-key").bearerAuth(token)),
                "two teams and no own value");
        assertNull(jsonList(HttpRequest.GET("/api/v1/credentials").bearerAuth(token)).getFirst().get("owner"));
        assertEquals("ops-value", json(HttpRequest.GET("/api/v1/credentials/deploy-key?team=ops").bearerAuth(token))
                .get("value"));
        assertEquals(HttpStatus.FORBIDDEN, status(HttpRequest.GET("/api/v1/credentials/deploy-key?team=other")
                .bearerAuth(token)));
        assertEquals(1, jsonList(HttpRequest.GET("/api/v1/credentials?team=ops").bearerAuth(token)).size());

        source.accept("carol-value");
        assertEquals(HttpStatus.CREATED, status(post("/api/credentials", Map.of("specId", deployKey.id().toString(),
                "value", "carol-value"), carol, org.code())));
        jobs.runDue();
        Map<String, Object> own = json(HttpRequest.GET("/api/v1/credentials/deploy-key").bearerAuth(token));
        assertEquals("carol-value", own.get("value"), "a person's own value comes first");
        assertEquals("self", own.get("owner"));

        // A session approved without the teams does not read their values.
        String plain = cliSession(DAVE);
        assertTrue(jsonList(HttpRequest.GET("/api/v1/credentials").bearerAuth(plain)).isEmpty());
    }

    // ---- SCIM ----

    @Test
    void aScimGroupLeadsItsTeamOnceAnAdminLinksIt() {
        rule(true, null, "team-");
        teamsOf(CAROL);
        String carolId = person(CAROL).id().toString();
        String scimToken = scimToken();

        // SCIM makes the team for a new name, but does not decide who is in it yet.
        Map<String, Object> group = scimJson(scim(HttpRequest.POST("/scim/v2/Groups",
                group("team-ops", List.of(carolId))), scimToken));
        String groupId = (String) group.get("id");
        Map<String, Object> team = teamByKey("ops");
        assertEquals("SIGN_IN", team.get("source"));
        assertTrue(teamsOf(CAROL).isEmpty(), "an unlinked SCIM group puts nobody in the team");
        assertEquals(List.of(groupId), candidates(team), "the admin is offered the group");

        // Only a global admin links it.
        assertEquals(HttpStatus.FORBIDDEN, status(post("/api/teams/" + team.get("id") + "/scim-group",
                Map.of("groupId", groupId), CAROL, org.code())));
        Map<String, Object> linked = follow(team, groupId);
        assertEquals("SCIM", linked.get("source"));
        assertEquals("team-ops", linked.get("scimGroup"));
        assertTrue(candidates(linked).isEmpty());
        assertEquals(List.of("ops"), teamsOf(CAROL).stream().map(t -> t.get("key")).toList(),
                "SCIM decides without the sign-in claim");
        assertTrue(teamsOf(BOB + "|team-ops").isEmpty(), "the claim does not count once SCIM leads the team");

        String token = cliSession(CAROL);
        scimJson(scim(HttpRequest.PUT("/scim/v2/Groups/" + groupId, group("team-ops", List.of())), scimToken));
        assertTrue(teamsOf(CAROL).isEmpty(), "removed at once");
        assertTrue(jsonList(get("/api/teams/" + team.get("id") + "/members", ADMIN, org.code())).isEmpty());

        // Renamed at the identity provider: the same team, under its new value.
        scimJson(scim(HttpRequest.PUT("/scim/v2/Groups/" + groupId, group("team-operations", List.of(carolId))),
                scimToken));
        Map<String, Object> renamed = teamByKey("ops");
        assertEquals(team.get("id"), renamed.get("id"));
        assertEquals("team-operations", renamed.get("value"));
        assertEquals(List.of("ops"), teamsOf(CAROL).stream().map(t -> t.get("key")).toList());
        assertEquals(1, jsonList(get("/api/teams", ADMIN, org.code())).size(), "no second team for the new name");
        assertEquals(HttpStatus.OK, status(HttpRequest.GET("/api/v1/credentials").bearerAuth(token)));

        // Renamed to a name the rule does not match: the team keeps its value.
        scimJson(scim(HttpRequest.PUT("/scim/v2/Groups/" + groupId, group("operations", List.of(carolId))),
                scimToken));
        assertEquals("team-operations", teamByKey("ops").get("value"));

        // Deleted: the team goes back to the sign-in claims.
        assertEquals(HttpStatus.NO_CONTENT, status(scim(HttpRequest.DELETE("/scim/v2/Groups/" + groupId),
                scimToken)));
        assertEquals("SIGN_IN", teamByKey("ops").get("source"));
        assertTrue(teamsOf(CAROL).isEmpty());
        assertEquals(List.of("ops"), teamsOf(BOB + "|team-operations").stream().map(t -> t.get("key")).toList());
        assertTrue(actions(team.get("id")).contains("TEAM_SCIM_LINKED"));
    }

    @Test
    void aScimGroupNamedLikeATeamDoesNotTakeItOver() {
        rule(true, null, "team-");
        assertEquals(List.of("payments"), teamsOf(BOB + "|team-payments").stream().map(t -> t.get("key")).toList());
        teamsOf(CAROL);
        String carolId = person(CAROL).id().toString();
        String scimToken = scimToken();

        // A squatter's group (a nested subgroup, or a duplicate name) arrives first, then the real one.
        String squatter = (String) scimJson(scim(HttpRequest.POST("/scim/v2/Groups",
                group("team-payments", List.of(carolId))), scimToken)).get("id");
        String real = (String) scimJson(scim(HttpRequest.POST("/scim/v2/Groups",
                group("team-payments", List.of())), scimToken)).get("id");
        Map<String, Object> team = teamByKey("payments");
        assertEquals("SIGN_IN", team.get("source"), "an existing team is never linked by name");
        assertTrue(teamsOf(CAROL).isEmpty(), "the squatter's members are not in the team");
        assertEquals(List.of("payments"), teamsOf(BOB + "|team-payments").stream().map(t -> t.get("key")).toList());
        assertEquals(java.util.Set.of(squatter, real), java.util.Set.copyOf(candidates(team)),
                "the admin sees both and picks one");

        Map<String, Object> linked = follow(team, real);
        assertEquals("SCIM", linked.get("source"));
        assertTrue(teamsOf(CAROL).isEmpty());
        assertEquals(HttpStatus.CONFLICT, status(post("/api/teams/" + team.get("id") + "/scim-group",
                Map.of("groupId", squatter), ADMIN, org.code())), "stop following first");

        // A group with another name cannot be linked.
        String other = (String) scimJson(scim(HttpRequest.POST("/scim/v2/Groups",
                group("team-other", List.of())), scimToken)).get("id");
        Map<String, Object> unlinked = json(post("/api/teams/" + team.get("id") + "/scim-group", nullGroup(), ADMIN,
                org.code()));
        assertEquals("SIGN_IN", unlinked.get("source"));
        assertEquals(HttpStatus.BAD_REQUEST, status(post("/api/teams/" + team.get("id") + "/scim-group",
                Map.of("groupId", other), ADMIN, org.code())));
    }

    // ---- helpers ----

    String scimToken() {
        return (String) json(post("/api/admin/settings/scim/token", Map.of(), ADMIN, org.code())).get("token");
    }

    @SuppressWarnings("unchecked")
    List<String> candidates(Map<String, Object> team) {
        Map<String, Object> fresh = json(get("/api/teams/" + team.get("id"), ADMIN, org.code()));
        return ((List<Map<String, Object>>) fresh.get("scimCandidates")).stream().map(c -> (String) c.get("id"))
                .toList();
    }

    Map<String, Object> follow(Map<String, Object> team, String groupId) {
        return json(post("/api/teams/" + team.get("id") + "/scim-group", Map.of("groupId", groupId), ADMIN,
                org.code()));
    }

    static Map<String, Object> nullGroup() {
        Map<String, Object> body = new HashMap<>();
        body.put("groupId", null);
        return body;
    }

    void rule(boolean enabled, String claim, String prefix) {
        Map<String, Object> body = new HashMap<>();
        body.put("enabled", enabled);
        body.put("claim", claim);
        body.put("prefix", prefix);
        json(put("/api/admin/settings/teams", body, ADMIN, org.code()));
    }

    /** Signs in (one request) and returns the teams the page context says the person is in. */
    @SuppressWarnings("unchecked")
    List<Map<String, Object>> teamsOf(String user) {
        return (List<Map<String, Object>>) json(get("/api/context", user, org.code())).get("teams");
    }

    @SuppressWarnings("unchecked")
    List<Map<String, Object>> teamsOf(String user, Map<String, Object> claims) {
        MutableHttpRequest<?> request = get("/api/context", user, org.code());
        try {
            request.header(TestAuthenticationFetcher.CLAIMS_HEADER,
                    mapper.writeValueAsString(claims));
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
        return (List<Map<String, Object>>) json(request).get("teams");
    }

    Map<String, Object> teamByKey(String key) {
        return jsonList(get("/api/teams", ADMIN, org.code())).stream().filter(t -> key.equals(t.get("key")))
                .findFirst().orElseThrow(() -> new AssertionError("no team " + key));
    }

    OrganizationUser person(String email) {
        return orgs.findPersonByEmail(org.id(), email).orElseThrow();
    }

    List<String> actions(Object teamId) {
        return audit.forSubject(org.id(), java.util.UUID.fromString(String.valueOf(teamId))).stream()
                .map(AuditEntry::action).toList();
    }

    MutableHttpRequest<?> submit(String user, String teamId, String value) {
        return post("/api/credentials", Map.of("specId", deployKey.id().toString(), "value", value, "as", teamId),
                user, org.code());
    }

    /** {@code credroster login} for this sign-in: approve in the browser, then swap the code for a session. */
    String cliSession(String user) {
        String code = (String) json(post("/api/cli-sessions/authorize", Map.of("challenge", CHALLENGE), user,
                org.code())).get("code");
        return (String) json(HttpRequest.POST("/api/v1/cli/session", Map.of("code", code, "verifier", VERIFIER)))
                .get("token");
    }

    Map<String, Object> group(String name, List<String> memberIds) {
        return Map.of("schemas", List.of("urn:ietf:params:scim:schemas:core:2.0:Group"), "displayName", name,
                "members", memberIds.stream().map(id -> Map.of("value", id)).toList());
    }

    MutableHttpRequest<?> scim(MutableHttpRequest<?> request, String token) {
        return request.bearerAuth(token).contentType(SCIM_JSON).accept(SCIM_JSON);
    }

    @SuppressWarnings("unchecked")
    Map<String, Object> scimJson(MutableHttpRequest<?> request) {
        return http.toBlocking().retrieve(request, Map.class);
    }

}
