package dev.credroster.source;

import dev.credroster.secretstore.SecretValue;
import dev.credroster.spec.CredentialSpec;
import io.micronaut.serde.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CloudflareSourceTest {

    private static final String API = "https://api.cloudflare.com/client/v4";
    private static final String ACCOUNT = "0123456789abcdef0123456789abcdef";
    private static final SourceSettings USER = new SourceSettings("cloudflare", null, Map.of());
    private static final SourceSettings OWNED = new SourceSettings("cloudflare", null, Map.of("accountId", ACCOUNT));

    private static final String VERIFY_OK = "{\"success\":true,\"errors\":[],\"result\":{\"id\":\"abc123\","
            + "\"status\":\"active\",\"expires_on\":\"2027-03-01T00:00:00Z\"}}";
    private static final String DETAILS = "{\"success\":true,\"result\":{\"id\":\"abc123\",\"policies\":["
            + "{\"effect\":\"allow\",\"permission_groups\":[{\"id\":\"1\",\"name\":\"DNS Write\"},"
            + "{\"id\":\"2\",\"name\":\"API Tokens Read\"}],\"resources\":{\"com.cloudflare.api.account.zone.z\":\"*\"}},"
            + "{\"effect\":\"deny\",\"permission_groups\":[{\"id\":\"3\",\"name\":\"Zone Settings Write\"}],"
            + "\"resources\":{}}]}}";

    private static CloudflareSource source(SourceHttp http) {
        return new CloudflareSource(http, ObjectMapper.getDefault());
    }

    private static CredentialSpec spec(String scopes, boolean allowUnverified) {
        return new CredentialSpec(UUID.randomUUID(), UUID.randomUUID(), "DNS edit", "dns-edit", "cloudflare", null,
                null, scopes, allowUnverified, null, Instant.EPOCH, true, null);
    }

    @Test
    void aTokenThatCanReadItselfReportsItsAllowedPermissionsAndExpiry() {
        ForgejoSourceTest.RouteHttp http = new ForgejoSourceTest.RouteHttp()
                .on("/user/tokens/verify", 200, VERIFY_OK)
                .on("/user/tokens/abc123", 200, DETAILS);
        Inspection i = source(http).inspect(SecretValue.of("cf-token"), USER);
        assertEquals(Liveness.LIVE, i.liveness());
        assertEquals(Optional.of(Set.of("DNS Write", "API Tokens Read")), i.grantedScopes());
        assertEquals(Optional.of(Instant.parse("2027-03-01T00:00:00Z")), i.expiresAt());
        assertEquals(List.of("GET " + API + "/user/tokens/verify", "GET " + API + "/user/tokens/abc123"), http.calls);
        assertEquals(Verdict.VERIFIED, VerdictEvaluator.evaluate(Set.of("DNS Write", "API Tokens Read"), i));
    }

    @Test
    void aTokenThatCannotReadItselfIsLiveWithoutScopes() {
        ForgejoSourceTest.RouteHttp http = new ForgejoSourceTest.RouteHttp()
                .on("/user/tokens/verify", 200, VERIFY_OK)
                .on("/user/tokens/abc123", 403, "{\"success\":false}");
        Inspection i = source(http).inspect(SecretValue.of("t"), USER);
        assertEquals(Liveness.LIVE, i.liveness());
        assertEquals(Optional.empty(), i.grantedScopes());
        assertEquals(Verdict.UNVERIFIABLE, VerdictEvaluator.evaluate(Set.of("DNS Write"), i));
    }

    @Test
    void refusedDisabledOrExpiredTokensAreDeadAndOtherAnswersUnknown() {
        assertEquals(Liveness.DEAD, source(new ForgejoSourceTest.RouteHttp().on("/verify", 401, "{}"))
                .inspect(SecretValue.of("t"), USER).liveness());
        assertEquals(Liveness.DEAD, source(new ForgejoSourceTest.RouteHttp().on("/verify", 400, "{}"))
                .inspect(SecretValue.of("t"), USER).liveness());
        assertEquals(Liveness.DEAD, source(new ForgejoSourceTest.RouteHttp().on("/verify", 200,
                "{\"result\":{\"id\":\"a\",\"status\":\"expired\"}}")).inspect(SecretValue.of("t"), USER).liveness());
        assertEquals(Liveness.UNKNOWN, source(new ForgejoSourceTest.RouteHttp().on("/verify", 503, ""))
                .inspect(SecretValue.of("t"), USER).liveness());
        assertEquals(Liveness.UNKNOWN, source(new ForgejoSourceTest.RouteHttp().on("/verify", 200, "not json"))
                .inspect(SecretValue.of("t"), USER).liveness());
    }

    @Test
    void withAnAccountIdAccountOwnedTokensAreTriedFirstThenUserTokens() {
        ForgejoSourceTest.RouteHttp owned = new ForgejoSourceTest.RouteHttp()
                .on("/accounts/" + ACCOUNT + "/tokens/verify", 200, VERIFY_OK)
                .on("/accounts/" + ACCOUNT + "/tokens/abc123", 200, DETAILS);
        Inspection i = source(owned).inspect(SecretValue.of("t"), OWNED);
        assertEquals(Optional.of(Set.of("DNS Write", "API Tokens Read")), i.grantedScopes());
        assertEquals("GET " + API + "/accounts/" + ACCOUNT + "/tokens/verify", owned.calls.get(0));

        ForgejoSourceTest.RouteHttp user = new ForgejoSourceTest.RouteHttp()
                .on("/accounts/" + ACCOUNT + "/tokens/verify", 401, "{}")
                .on("/user/tokens/verify", 200, VERIFY_OK);
        assertEquals(Liveness.LIVE, source(user).inspect(SecretValue.of("t"), OWNED).liveness());
        assertEquals("GET " + API + "/user/tokens/verify", user.calls.get(1));

        ForgejoSourceTest.RouteHttp neither = new ForgejoSourceTest.RouteHttp().on("/tokens/verify", 401, "{}");
        assertEquals(Liveness.DEAD, source(neither).inspect(SecretValue.of("t"), OWNED).liveness());
    }

    @Test
    void anInvalidAccountIdIsNeverPutInAUrl() {
        ForgejoSourceTest.RouteHttp http = new ForgejoSourceTest.RouteHttp();
        SourceSettings bad = new SourceSettings("cloudflare", null, Map.of("accountId", "../../zones"));
        assertEquals(Liveness.UNKNOWN, source(http).inspect(SecretValue.of("t"), bad).liveness());
        assertTrue(http.calls.isEmpty());
        assertFalse(source(http).checkSpec(spec("API Tokens Read", false), bad).valid());
    }

    @Test
    void aVerifiedSpecMustIncludeAPermissionToReadTheToken() {
        CloudflareSource cf = source(new ForgejoSourceTest.RouteHttp());
        assertTrue(cf.checkSpec(spec("DNS Write,API Tokens Read", false), USER).valid());
        assertTrue(cf.checkSpec(spec("DNS Write,Account API Tokens Read", false), OWNED).valid());
        assertTrue(cf.checkSpec(spec("DNS Write", true), USER).valid());
        assertFalse(cf.checkSpec(spec("DNS Write", false), USER).valid());
        assertFalse(cf.checkSpec(spec("", false), USER).valid());
        assertFalse(cf.checkSpec(spec("API Tokens Read,<script>", false), USER).valid());
    }

    @Test
    void theGuideListsThePermissionsAndLinksToTheRightTokensPage() {
        CloudflareSource cf = source(new ForgejoSourceTest.RouteHttp());
        List<GuideStep> steps = cf.guide(spec("DNS Write,API Tokens Read", false), USER);
        assertTrue(((GuideStep.Instructions) steps.get(0)).text().contains("DNS Write, API Tokens Read"));
        assertEquals("https://dash.cloudflare.com/profile/api-tokens", ((GuideStep.DeepLink) steps.get(1)).url());
        GuideStep.DeepLink owned = (GuideStep.DeepLink) cf.guide(spec("", true), OWNED).get(1);
        assertEquals("https://dash.cloudflare.com/" + ACCOUNT + "/api-tokens", owned.url());
    }

    @Test
    void thePickerSuggestsPermissionGroupsByWhereTheyApplyAndEveryOneIsAValidScope() {
        CloudflareSource cf = source(new ForgejoSourceTest.RouteHttp());
        Map<String, List<String>> groups = cf.scopeSuggestions();
        assertEquals(List.of("User", "Account", "Zone"), List.copyOf(groups.keySet()));
        assertTrue(groups.get("User").contains("API Tokens Read"));
        assertTrue(groups.get("Account").contains("Account API Tokens Read"));
        assertTrue(groups.get("Zone").containsAll(List.of("DNS Write", "Zone Read")));
        assertTrue(groups.values().stream().allMatch(names -> names.size() == Set.copyOf(names).size()));
        // Each suggestion must be usable: the spec check accepts it, and none holds the comma scopes are joined with.
        for (List<String> names : groups.values()) {
            for (String name : names) {
                assertFalse(name.contains(","), name);
                assertTrue(cf.checkSpec(spec(name + ",API Tokens Read", false), USER).valid(), name);
            }
        }
    }

    @Test
    void cloudflareTokensAreNotRevokedAtCloudflare() {
        assertFalse(source(new ForgejoSourceTest.RouteHttp()).canRevoke(USER));
    }
}
