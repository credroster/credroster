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

class PocketIdSourceTest {

    private static final SourceSettings ID = new SourceSettings("pocket-id", "https://id.example.com/", Map.of());
    private static final String ME = "{\"id\":\"4f1c\",\"username\":\"svc-sync\",\"email\":\"svc@example.com\"}";
    private static final String ONE_KEY = "{\"data\":[{\"id\":\"k1\",\"name\":\"sync\",\"scopes\":[\"users:read\","
            + "\"account:api-keys\"],\"expiresAt\":\"2027-02-01T00:00:00Z\"}],\"pagination\":{\"totalItems\":1}}";
    private static final String TWO_KEYS = "{\"data\":[{\"id\":\"k1\",\"scopes\":[\"users:read\"]},{\"id\":\"k2\","
            + "\"scopes\":[\"users:write\"]}],\"pagination\":{\"totalItems\":2}}";
    private static final String MISSING_SCOPE = "{\"type\":\"about:blank\",\"title\":\"Forbidden\",\"status\":403,"
            + "\"code\":\"forbidden\",\"details\":{\"required_scope\":\"account:read\"}}";

    private static PocketIdSource source(SourceHttp http) {
        return new PocketIdSource(http, ObjectMapper.getDefault());
    }

    private static CredentialSpec spec(String scopes, boolean allowUnverified) {
        return new CredentialSpec(UUID.randomUUID(), UUID.randomUUID(), "Sync", "sync", "pocket-id", null, null,
                scopes, allowUnverified, null, Instant.EPOCH, true, null);
    }

    @Test
    void theOnlyKeyOnAnAccountReportsItsScopesAndExpiry() {
        ForgejoSourceTest.RouteHttp http = new ForgejoSourceTest.RouteHttp()
                .on("/api/users/me", 200, ME)
                .on("/api/api-keys?pagination%5Blimit%5D=2", 200, ONE_KEY);
        Inspection i = source(http).inspect(SecretValue.of("pid_ak_x"), ID);
        assertEquals(Liveness.LIVE, i.liveness());
        assertEquals(Optional.of(Set.of("users:read", "account:api-keys")), i.grantedScopes());
        assertEquals(Optional.of(Instant.parse("2027-02-01T00:00:00Z")), i.expiresAt());
        assertEquals(Optional.of("user 4f1c"), i.sourceSubject());
        assertEquals(Optional.of("svc-sync"), i.sourceAccountName());
        assertEquals("GET https://id.example.com/api/users/me", http.calls.get(0));
        assertEquals(Verdict.VERIFIED, VerdictEvaluator.evaluate(Set.of("users:read", "account:api-keys"), i));
    }

    @Test
    void withSeveralKeysOrNoRightToListThemTheKeyIsAttested() {
        Inspection several = source(new ForgejoSourceTest.RouteHttp().on("/api/users/me", 200, ME)
                .on("limit%5D=2", 200, TWO_KEYS)).inspect(SecretValue.of("t"), ID);
        assertEquals(Liveness.LIVE, several.liveness());
        assertEquals(Optional.empty(), several.grantedScopes());
        Inspection cannotList = source(new ForgejoSourceTest.RouteHttp().on("/api/users/me", 200, ME)
                .on("limit%5D=2", 403, MISSING_SCOPE)).inspect(SecretValue.of("t"), ID);
        assertEquals(Optional.empty(), cannotList.grantedScopes());
        assertEquals(Verdict.UNVERIFIABLE, VerdictEvaluator.evaluate(Set.of("users:read"), cannotList));
    }

    @Test
    void aKeyWithoutAccountReadIsLiveWithAnUnknownAccount() {
        Inspection i = source(new ForgejoSourceTest.RouteHttp().on("/api/users/me", 403, MISSING_SCOPE)
                .on("limit%5D=2", 200, ONE_KEY)).inspect(SecretValue.of("t"), ID);
        assertEquals(Liveness.LIVE, i.liveness());
        assertEquals(Optional.empty(), i.sourceSubject());
        assertEquals(Optional.of(Set.of("users:read", "account:api-keys")), i.grantedScopes());
    }

    @Test
    void refusedKeysAreDeadAndOtherAnswersUnknown() {
        assertEquals(Liveness.DEAD, source(new ForgejoSourceTest.RouteHttp().on("/api/users/me", 401,
                "{\"code\":\"not_signed_in\"}")).inspect(SecretValue.of("t"), ID).liveness());
        assertEquals(Liveness.DEAD, source(new ForgejoSourceTest.RouteHttp().on("/api/users/me", 403,
                "{\"code\":\"user_disabled\",\"detail\":\"user is disabled\"}")).inspect(SecretValue.of("t"), ID)
                .liveness());
        assertEquals(Liveness.UNKNOWN, source(new ForgejoSourceTest.RouteHttp().on("/api/users/me", 502, ""))
                .inspect(SecretValue.of("t"), ID).liveness());
        ForgejoSourceTest.RouteHttp none = new ForgejoSourceTest.RouteHttp();
        assertEquals(Liveness.UNKNOWN, source(none).inspect(SecretValue.of("t"),
                new SourceSettings("pocket-id", null, Map.of())).liveness());
        assertTrue(none.calls.isEmpty());
    }

    @Test
    void aVerifiedSpecNeedsTheRightToListKeys() {
        PocketIdSource pid = source(new ForgejoSourceTest.RouteHttp());
        assertTrue(pid.checkSpec(spec("users:read,account:api-keys", false), ID).valid());
        assertTrue(pid.checkSpec(spec("users:read", true), ID).valid());
        assertFalse(pid.checkSpec(spec("users:read", false), ID).valid());
        assertFalse(pid.checkSpec(spec("account:session,account:api-keys", false), ID).valid());
        assertFalse(pid.checkSpec(spec("users:read", true), new SourceSettings("pocket-id", null, Map.of()))
                .valid());
        assertFalse(pid.canRevoke(ID));
    }

    @Test
    void theGuideLinksToTheInstance() {
        List<GuideStep> steps = source(new ForgejoSourceTest.RouteHttp()).guide(spec("users:read,account:api-keys",
                false), ID);
        assertTrue(steps.stream().anyMatch(s -> s instanceof GuideStep.DeepLink d
                && d.url().equals("https://id.example.com")));
        assertTrue(steps.stream().anyMatch(s -> s instanceof GuideStep.Instructions t
                && t.text().contains("only API key")));
    }
}
