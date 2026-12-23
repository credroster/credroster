package dev.credroster.source;

import dev.credroster.secretstore.SecretValue;
import dev.credroster.spec.CredentialSpec;
import io.micronaut.serde.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VaultFamilySourceTest {

    private static final SourceSettings BAO = new SourceSettings("openbao", "https://bao.example.com", Map.of());

    private static final String LOOKUP = "{\"request_id\":\"r\",\"data\":{\"accessor\":\"acc\","
            + "\"display_name\":\"token-ci\",\"entity_id\":\"7d2e3179-f69b-450c-7179-ac8ee8bd8ca9\","
            + "\"expire_time\":\"2027-01-10T12:00:00.123456Z\",\"policies\":[\"default\",\"deploy\"],"
            + "\"identity_policies\":[\"read-only\"],\"renewable\":true,\"type\":\"service\"}}";

    /** Records each request's headers too. */
    static class HeaderHttp extends ForgejoSourceTest.RouteHttp {
        final List<Map<String, String>> headers = new ArrayList<>();

        @Override
        public Optional<Result> send(String method, String url, Map<String, String> h, String body) {
            headers.add(h);
            return super.send(method, url, h, body);
        }
    }

    private static VaultFamilySource bao(SourceHttp http) {
        return new OpenBaoSource(http, ObjectMapper.getDefault());
    }

    private static CredentialSpec spec(String scopes) {
        return new CredentialSpec(UUID.randomUUID(), UUID.randomUUID(), "Deploy", "deploy", "openbao", null, null,
                scopes, false, null, Instant.EPOCH, true, null);
    }

    @Test
    void aTokenReportsItsOwnAndIdentityPoliciesExpiryAndEntity() {
        HeaderHttp http = new HeaderHttp();
        http.on("/v1/auth/token/lookup-self", 200, LOOKUP);
        Inspection i = bao(http).inspect(SecretValue.of("s.abc"), BAO);
        assertEquals(Liveness.LIVE, i.liveness());
        assertEquals(Optional.of(Set.of("default", "deploy", "read-only")), i.grantedScopes());
        assertEquals(Optional.of(Instant.parse("2027-01-10T12:00:00.123456Z")), i.expiresAt());
        assertEquals(Optional.of("entity 7d2e3179-f69b-450c-7179-ac8ee8bd8ca9"), i.sourceSubject());
        assertEquals(Optional.of("token-ci"), i.sourceAccountName());
        assertEquals(List.of("GET https://bao.example.com/v1/auth/token/lookup-self"), http.calls);
        assertEquals("s.abc", http.headers.get(0).get("X-Vault-Token"));
        assertFalse(http.headers.get(0).containsKey("X-Vault-Namespace"));
        assertEquals(Verdict.VERIFIED, VerdictEvaluator.evaluate(Set.of("default", "deploy", "read-only"), i));
        assertEquals(Verdict.VIOLATION, VerdictEvaluator.evaluate(Set.of("default", "deploy"), i));
    }

    @Test
    void aTokenWithoutEntityOrExpiryIsMatchedOnItsDisplayName() {
        ForgejoSourceTest.RouteHttp http = new ForgejoSourceTest.RouteHttp().on("/lookup-self", 200,
                "{\"data\":{\"display_name\":\"root\",\"entity_id\":\"\",\"expire_time\":null,"
                        + "\"policies\":[\"root\"]}}");
        Inspection i = bao(http).inspect(SecretValue.of("t"), BAO);
        assertEquals(Optional.of(Set.of("root")), i.grantedScopes());
        assertEquals(Optional.empty(), i.expiresAt());
        assertEquals(Optional.of("root"), i.sourceSubject());
    }

    @Test
    void refusedTokensAreDeadAndOtherAnswersUnknown() {
        assertEquals(Liveness.DEAD, bao(new ForgejoSourceTest.RouteHttp().on("/lookup-self", 403,
                "{\"errors\":[\"permission denied\"]}")).inspect(SecretValue.of("t"), BAO).liveness());
        assertEquals(Liveness.UNKNOWN, bao(new ForgejoSourceTest.RouteHttp().on("/lookup-self", 503, ""))
                .inspect(SecretValue.of("t"), BAO).liveness());
        assertEquals(Liveness.UNKNOWN, bao(new ForgejoSourceTest.RouteHttp().on("/lookup-self", 200, "{}"))
                .inspect(SecretValue.of("t"), BAO).liveness());
        ForgejoSourceTest.RouteHttp none = new ForgejoSourceTest.RouteHttp();
        assertEquals(Liveness.UNKNOWN, bao(none).inspect(SecretValue.of("t"),
                new SourceSettings("openbao", null, Map.of())).liveness());
        assertTrue(none.calls.isEmpty());
    }

    @Test
    void theNamespaceIsSentAndATrailingV1IsAccepted() {
        HeaderHttp http = new HeaderHttp();
        http.on("/lookup-self", 200, LOOKUP);
        SourceSettings vault = new SourceSettings("vault", "https://vault.example.com/v1/", Map.of("namespace",
                "team-a/"));
        new VaultSource(http, ObjectMapper.getDefault()).inspect(SecretValue.of("t"), vault);
        assertEquals("GET https://vault.example.com/v1/auth/token/lookup-self", http.calls.get(0));
        assertEquals("team-a", http.headers.get(0).get("X-Vault-Namespace"));
    }

    @Test
    void revokeSelfRevokesTheToken() {
        ForgejoSourceTest.RouteHttp http = new ForgejoSourceTest.RouteHttp().on("/revoke-self", 204, "");
        assertEquals(RevokeResult.Status.REVOKED, bao(http).revoke(SecretValue.of("t"), BAO).status());
        assertEquals("POST https://bao.example.com/v1/auth/token/revoke-self", http.calls.get(0));
        assertEquals(RevokeResult.Status.FAILED, bao(new ForgejoSourceTest.RouteHttp().on("/revoke-self", 400,
                "{\"errors\":[\"batch tokens cannot be revoked\"]}")).revoke(SecretValue.of("t"), BAO).status());
        assertTrue(bao(http).canRevoke(BAO));
    }

    @Test
    void specsNamePoliciesInLowerCaseAndNeedAnAddress() {
        VaultFamilySource bao = bao(new ForgejoSourceTest.RouteHttp());
        assertTrue(bao.checkSpec(spec("default,deploy"), BAO).valid());
        assertFalse(bao.checkSpec(spec("Deploy"), BAO).valid());
        assertFalse(bao.checkSpec(spec("deploy policy"), BAO).valid());
        assertFalse(bao.checkSpec(spec(""), BAO).valid());
        assertFalse(bao.checkSpec(spec("deploy"), new SourceSettings("openbao", null, Map.of())).valid());
        assertFalse(bao.checkSpec(spec("deploy"), new SourceSettings("openbao", "https://bao.example.com",
                Map.of("namespace", "../x y"))).valid());
    }

    @Test
    void theGuideGivesACommandWithThePolicies() {
        String withDefault = text(bao(new ForgejoSourceTest.RouteHttp()).guide(spec("default,deploy"), BAO));
        assertTrue(withDefault.contains("bao token create -policy=deploy"));
        assertFalse(withDefault.contains("-no-default-policy"));
        String without = text(new VaultSource(new ForgejoSourceTest.RouteHttp(), ObjectMapper.getDefault())
                .guide(spec("deploy"), BAO));
        assertTrue(without.contains("vault token create -policy=deploy -no-default-policy"));
        assertTrue(without.contains("auth/token/lookup-self"));
    }

    private static String text(List<GuideStep> steps) {
        return String.join("\n", steps.stream().filter(s -> s instanceof GuideStep.Instructions)
                .map(s -> ((GuideStep.Instructions) s).text()).toList());
    }
}
