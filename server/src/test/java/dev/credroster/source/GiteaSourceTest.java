package dev.credroster.source;

import dev.credroster.secretstore.SecretValue;
import io.micronaut.serde.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GiteaSourceTest {

    /** Answers every request with one result (or none: unreachable) and records what was asked. */
    static class StubHttp extends SourceHttp {
        final List<String> calls = new ArrayList<>();
        final List<Map<String, String>> headers = new ArrayList<>();
        Result result;

        StubHttp(int status, String body) {
            super(null, new OutboundUrlGuard(true));
            this.result = new Result(status, Map.of(), body);
        }

        StubHttp() {
            super(null, new OutboundUrlGuard(true));
        }

        @Override
        public Optional<Result> send(String method, String url, Map<String, String> h, String body) {
            calls.add(method + " " + url);
            headers.add(h);
            return Optional.ofNullable(result);
        }
    }

    private static GiteaSource source(StubHttp http) {
        return new GiteaSource(http, ObjectMapper.getDefault());
    }

    private static SourceSettings settings(String baseUrl) {
        return new SourceSettings("gitea", baseUrl, Map.of());
    }

    @Test
    void aWorkingTokenIsLiveWithItsAccountAndNothingElse() {
        StubHttp http = new StubHttp(200, "{\"id\":7,\"login\":\"alice\",\"email\":\"alice@example.com\"}");
        Inspection i = source(http).inspect(SecretValue.of("tok"), settings("https://gitea.example.com/api/v1"));
        assertEquals(Liveness.LIVE, i.liveness());
        assertEquals(Optional.of("user 7"), i.sourceSubject(), "the id, so a rename is not a different account");
        assertEquals(Optional.of("alice"), i.sourceAccountName());
        assertTrue(i.grantedScopes().isEmpty(), "Gitea cannot report scopes");
        assertTrue(i.expiresAt().isEmpty(), "or expiry");
        assertEquals("GET https://gitea.example.com/api/v1/user", http.calls.get(0));
        assertEquals("token tok", http.headers.get(0).get("Authorization"));
    }

    @Test
    void aValidTokenWithoutReadUserIsLiveButNobodysAccount() {
        // Gitea: 403 "token does not have at least one of required scope(s): [read:user]" means the token is valid.
        StubHttp http = new StubHttp(403, "{\"message\":\"token does not have at least one of required scope(s): "
                + "[read:user]\",\"url\":\"https://x/api/swagger\"}");
        Inspection i = source(http).inspect(SecretValue.of("tok"), settings(null));
        assertEquals(Liveness.LIVE, i.liveness());
        assertTrue(i.sourceSubject().isEmpty());
    }

    @Test
    void aRefusedTokenIsDeadAndOtherAnswersAreUnknown() {
        assertEquals(Liveness.DEAD, source(new StubHttp(401, "{\"message\":\"user does not exist [uid: 0, name: ]\"}"))
                .inspect(SecretValue.of("t"), settings(null)).liveness());
        // A 403 that is not about scopes (an IP allow list, a disabled account) says nothing about the token.
        assertEquals(Liveness.UNKNOWN, source(new StubHttp(403, "{\"message\":\"Your account is disabled.\"}"))
                .inspect(SecretValue.of("t"), settings(null)).liveness());
        assertEquals(Liveness.UNKNOWN, source(new StubHttp(503, "")).inspect(SecretValue.of("t"), settings(null))
                .liveness());
        assertEquals(Liveness.UNKNOWN, source(new StubHttp(200, "<html>sign in</html>"))
                .inspect(SecretValue.of("t"), settings(null)).liveness(), "a login page is not an answer");
        assertEquals(Liveness.UNKNOWN, source(new StubHttp(200, "{\"login\":\"alice\"}"))
                .inspect(SecretValue.of("t"), settings(null)).liveness(), "no id, no account");
        assertEquals(Liveness.UNKNOWN, source(new StubHttp()).inspect(SecretValue.of("t"), settings(null)).liveness(),
                "unreachable");
    }

    @Test
    void theBaseUrlIsTheInstanceOrItsApiRootAndDefaultsToGiteaCom() {
        for (String base : new String[] {null, ""}) {
            StubHttp http = new StubHttp(401, "");
            source(http).inspect(SecretValue.of("t"), settings(base));
            assertEquals("GET https://gitea.com/api/v1/user", http.calls.get(0));
        }
        for (String base : new String[] {"https://git.example.com", "https://git.example.com/",
                "https://git.example.com/api/v1", "https://git.example.com/api/v1/"}) {
            StubHttp http = new StubHttp(401, "");
            source(http).inspect(SecretValue.of("t"), settings(base));
            assertEquals("GET https://git.example.com/api/v1/user", http.calls.get(0), base);
        }
        StubHttp http = new StubHttp(401, "");
        source(http).inspect(SecretValue.of("t"), settings("https://example.com/gitea"));
        assertEquals("GET https://example.com/gitea/api/v1/user", http.calls.get(0), "an instance under a path");
    }

    @Test
    void itCannotCheckScopesExpiryOrRevoke() {
        GiteaSource gitea = source(new StubHttp(204, ""));
        assertTrue(gitea.descriptor().capabilities().isEmpty());
        assertTrue(gitea.descriptor().knownScopes().isEmpty());
        assertFalse(gitea.canRevoke(settings(null)));
        assertEquals(RevokeResult.Status.UNSUPPORTED, gitea.revoke(SecretValue.of("t"), settings(null)).status());
    }

    @Test
    void theGuideLinksToTheInstancesTokenPage() {
        List<GuideStep> steps = source(new StubHttp(200, "{}")).guide(null, settings("https://git.example.com/api/v1"));
        assertTrue(steps.stream().anyMatch(s -> s instanceof GuideStep.DeepLink d
                && d.url().equals("https://git.example.com/user/settings/applications")), steps.toString());
    }
}
