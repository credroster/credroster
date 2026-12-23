package dev.credroster.source;

import dev.credroster.secretstore.SecretValue;
import dev.credroster.spec.CredentialSpec;
import io.micronaut.serde.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AtlassianSourceTest {

    private static final String SITE = "https://example.atlassian.net";
    private static final String CLOUD_ID = "0b6c3b9e-1f2a-4c3d-9e8f-123456789abc";
    private static final SourceSettings JIRA = new SourceSettings("atlassian", SITE + "/jira", Map.of());
    private static final SourceSettings CONFLUENCE = new SourceSettings("atlassian", SITE,
            Map.of("product", "confluence"));
    private static final String MYSELF = "{\"accountId\":\"5b10a2844c20165700ede21g\","
            + "\"emailAddress\":\"dev@example.com\",\"displayName\":\"Example Dev\",\"active\":true}";
    private static final String TENANT = "{\"cloudId\":\"" + CLOUD_ID + "\"}";
    private static final SecretValue VALUE = SecretValue.of("dev@example.com:ATATT3x");

    private static AtlassianSource source(SourceHttp http) {
        return new AtlassianSource(http, ObjectMapper.getDefault());
    }

    @Test
    void aClassicTokenIsCheckedAtTheSiteAndAttested() {
        VaultFamilySourceTest.HeaderHttp http = new VaultFamilySourceTest.HeaderHttp();
        http.on("/rest/api/3/myself", 200, MYSELF);
        Inspection i = source(http).inspect(VALUE, JIRA);
        assertEquals(Liveness.LIVE, i.liveness());
        assertEquals(Optional.empty(), i.grantedScopes());
        assertEquals(Optional.of("5b10a2844c20165700ede21g"), i.sourceSubject());
        assertEquals(Optional.of("dev@example.com"), i.sourceAccountName());
        assertEquals(List.of("GET " + SITE + "/rest/api/3/myself"), http.calls);
        assertEquals("Basic " + Base64.getEncoder().encodeToString("dev@example.com:ATATT3x"
                .getBytes(StandardCharsets.UTF_8)), http.headers.get(0).get("Authorization"));
        assertEquals(Verdict.UNVERIFIABLE, VerdictEvaluator.evaluate(Set.of(), i));
    }

    @Test
    void aScopedTokenRefusedAtTheSiteIsCheckedThroughTheGateway() {
        ForgejoSourceTest.RouteHttp http = new ForgejoSourceTest.RouteHttp()
                .on("/ex/jira/" + CLOUD_ID + "/rest/api/3/myself", 200, MYSELF)
                .on(SITE + "/rest/api/3/myself", 401, "")
                .on("/_edge/tenant_info", 200, TENANT);
        Inspection i = source(http).inspect(VALUE, JIRA);
        assertEquals(Liveness.LIVE, i.liveness());
        assertEquals(List.of("GET " + SITE + "/rest/api/3/myself", "GET " + SITE + "/_edge/tenant_info",
                "GET https://api.atlassian.com/ex/jira/" + CLOUD_ID + "/rest/api/3/myself"), http.calls);
    }

    @Test
    void aTokenRefusedEverywhereIsDeadAndAMissingUserScopeIsUnknown() {
        ForgejoSourceTest.RouteHttp refused = new ForgejoSourceTest.RouteHttp()
                .on("/myself", 401, "").on("/_edge/tenant_info", 200, TENANT);
        assertEquals(Liveness.DEAD, source(refused).inspect(VALUE, JIRA).liveness());
        ForgejoSourceTest.RouteHttp noScope = new ForgejoSourceTest.RouteHttp()
                .on("/ex/jira/" + CLOUD_ID + "/rest/api/3/myself", 403, "")
                .on("/myself", 401, "").on("/_edge/tenant_info", 200, TENANT);
        Inspection i = source(noScope).inspect(VALUE, JIRA);
        assertEquals(Liveness.UNKNOWN, i.liveness());
        assertTrue(i.note().contains("read:jira-user"));
        ForgejoSourceTest.RouteHttp badTenant = new ForgejoSourceTest.RouteHttp()
                .on("/myself", 401, "").on("/_edge/tenant_info", 200, "{\"cloudId\":\"../../x\"}");
        assertEquals(Liveness.UNKNOWN, source(badTenant).inspect(VALUE, JIRA).liveness());
        assertEquals(2, badTenant.calls.size());
    }

    @Test
    void confluenceUsesItsCurrentUserEndpointAndAnAnonymousAnswerIsDead() {
        ForgejoSourceTest.RouteHttp http = new ForgejoSourceTest.RouteHttp().on("/wiki/rest/api/user/current", 200,
                "{\"type\":\"known\",\"accountId\":\"abc\",\"email\":\"dev@example.com\"}");
        assertEquals(Optional.of("abc"), source(http).inspect(VALUE, CONFLUENCE).sourceSubject());
        assertEquals("GET " + SITE + "/wiki/rest/api/user/current", http.calls.get(0));
        assertEquals(Liveness.DEAD, source(new ForgejoSourceTest.RouteHttp().on("/user/current", 200,
                "{\"type\":\"anonymous\"}")).inspect(VALUE, CONFLUENCE).liveness());
    }

    @Test
    void aValueWithoutAnEmailIsDeadAndNeverSent() {
        ForgejoSourceTest.RouteHttp http = new ForgejoSourceTest.RouteHttp();
        assertEquals(Liveness.DEAD, source(http).inspect(SecretValue.of("ATATT3x"), JIRA).liveness());
        assertEquals(Liveness.DEAD, source(http).inspect(SecretValue.of("dev@example.com:"), JIRA).liveness());
        assertTrue(http.calls.isEmpty());
    }

    @Test
    void specsNeedASiteAndAKnownProduct() {
        AtlassianSource a = source(new ForgejoSourceTest.RouteHttp());
        CredentialSpec spec = new CredentialSpec(UUID.randomUUID(), UUID.randomUUID(), "Jira", "jira", "atlassian",
                null, null, "", true, null, Instant.EPOCH, true, null);
        assertTrue(a.checkSpec(spec, JIRA).valid());
        assertFalse(a.checkSpec(spec, new SourceSettings("atlassian", null, Map.of())).valid());
        assertFalse(a.checkSpec(spec, new SourceSettings("atlassian", SITE, Map.of("product", "bitbucket")))
                .valid());
        assertFalse(a.canRevoke(JIRA));
    }
}
