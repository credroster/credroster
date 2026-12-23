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

class BuildkiteSourceTest {

    private static final SourceSettings DEFAULT = new SourceSettings("buildkite", null, Map.of());

    /** Buildkite's documented example answer. */
    private static final String TOKEN = "{\"uuid\":\"b63254c0-3271-4a98-8270-7cfbd6c2f14e\","
            + "\"scopes\":[\"read_builds\",\"read_pipelines\"],\"description\":\"Development Token\","
            + "\"created_at\":\"2025-07-16T06:07:42Z\",\"expires_at\":\"2025-07-23T06:07:42Z\","
            + "\"user\":{\"email\":\"dev@example.com\",\"name\":\"Example Dev\"}}";

    private static BuildkiteSource source(SourceHttp http) {
        return new BuildkiteSource(http, ObjectMapper.getDefault());
    }

    private static CredentialSpec spec(String scopes) {
        return new CredentialSpec(UUID.randomUUID(), UUID.randomUUID(), "Builds", "builds", "buildkite", null, null,
                scopes, false, null, Instant.EPOCH, true, null);
    }

    @Test
    void aTokenReportsItsScopesExpiryAndOwner() {
        ForgejoSourceTest.RouteHttp http = new ForgejoSourceTest.RouteHttp().on("/v2/access-token", 200, TOKEN);
        Inspection i = source(http).inspect(SecretValue.of("bkua_x"), DEFAULT);
        assertEquals(Liveness.LIVE, i.liveness());
        assertEquals(Optional.of(Set.of("read_builds", "read_pipelines")), i.grantedScopes());
        assertEquals(Optional.of(Instant.parse("2025-07-23T06:07:42Z")), i.expiresAt());
        assertEquals(Optional.of("dev@example.com"), i.sourceSubject());
        assertEquals(Optional.of("Example Dev"), i.sourceAccountName());
        assertEquals(List.of("GET https://api.buildkite.com/v2/access-token"), http.calls);
        assertEquals(Verdict.VERIFIED, VerdictEvaluator.evaluate(Set.of("read_builds", "read_pipelines"), i));
        assertEquals(Verdict.VIOLATION, VerdictEvaluator.evaluate(Set.of("read_builds"), i));
    }

    @Test
    void aTokenThatDoesNotExpireHasNoExpiry() {
        Inspection i = source(new ForgejoSourceTest.RouteHttp().on("/v2/access-token", 200,
                "{\"uuid\":\"u\",\"scopes\":[],\"expires_at\":null}")).inspect(SecretValue.of("t"), DEFAULT);
        assertEquals(Liveness.LIVE, i.liveness());
        assertEquals(Optional.empty(), i.expiresAt());
        assertEquals(Optional.of(Set.of()), i.grantedScopes());
    }

    @Test
    void refusedTokensAreDeadAndOtherAnswersUnknown() {
        assertEquals(Liveness.DEAD, source(new ForgejoSourceTest.RouteHttp().on("/access-token", 401, "{}"))
                .inspect(SecretValue.of("t"), DEFAULT).liveness());
        assertEquals(Liveness.UNKNOWN, source(new ForgejoSourceTest.RouteHttp().on("/access-token", 500, ""))
                .inspect(SecretValue.of("t"), DEFAULT).liveness());
        assertEquals(Liveness.UNKNOWN, source(new ForgejoSourceTest.RouteHttp().on("/access-token", 200, "[]"))
                .inspect(SecretValue.of("t"), DEFAULT).liveness());
    }

    @Test
    void theTokenRevokesItself() {
        ForgejoSourceTest.RouteHttp http = new ForgejoSourceTest.RouteHttp().on("/v2/access-token", 204, "");
        assertEquals(RevokeResult.Status.REVOKED, source(http).revoke(SecretValue.of("t"),
                new SourceSettings("buildkite", "https://api.buildkite.com/v2/", Map.of())).status());
        assertEquals("DELETE https://api.buildkite.com/v2/access-token", http.calls.get(0));
        assertEquals(RevokeResult.Status.FAILED, source(new ForgejoSourceTest.RouteHttp()
                .on("/access-token", 401, "")).revoke(SecretValue.of("t"), DEFAULT).status());
    }

    @Test
    void specsUseBuildkiteScopes() {
        BuildkiteSource bk = source(new ForgejoSourceTest.RouteHttp());
        assertTrue(bk.checkSpec(spec("read_builds,write_builds,graphql"), DEFAULT).valid());
        assertFalse(bk.checkSpec(spec("read_builds,repo"), DEFAULT).valid());
        List<GuideStep> steps = bk.guide(spec("read_builds"), DEFAULT);
        assertTrue(((GuideStep.Instructions) steps.get(0)).text().contains("read_builds"));
        assertEquals("https://buildkite.com/user/api-access-tokens/new", ((GuideStep.DeepLink) steps.get(1)).url());
    }
}
