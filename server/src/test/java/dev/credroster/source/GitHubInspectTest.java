package dev.credroster.source;

import dev.credroster.secretstore.SecretValue;
import io.micronaut.serde.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

class GitHubInspectTest {

    static class FixedHttp extends SourceHttp {
        final Result result;
        String sent;
        String bodySent;

        FixedHttp(int status, Map<String, String> headers, String body) {
            super(null, new OutboundUrlGuard(true));
            this.result = new Result(status, headers, body);
        }

        @Override
        public Optional<Result> get(String url, Map<String, String> headers) {
            return Optional.of(result);
        }

        @Override
        public Optional<Result> send(String method, String url, Map<String, String> headers, String body) {
            sent = method + " " + url;
            bodySent = body;
            return Optional.of(result);
        }
    }

    private Inspection inspect(int status, Map<String, String> headers, String body) {
        return new GitHubSource(new FixedHttp(status, headers, body), ObjectMapper.getDefault())
                .inspect(SecretValue.of("ghp_x"), new SourceSettings("github", null, Map.of()));
    }

    @Test
    void aForbiddenAnswerIsNotTreatedAsARejectedTokenAndSaysWhy() {
        Inspection i = inspect(403, Map.of(), "{\"message\":\"API rate limit exceeded\"}");
        assertEquals(Liveness.UNKNOWN, i.liveness());
        assertEquals("GitHub answered 403: API rate limit exceeded", i.note());
    }

    @Test
    void revocationGoesToGitHubsRevocationApiAndIsOnlyRequested() {
        FixedHttp http = new FixedHttp(202, Map.of(), "");
        RevokeResult result = new GitHubSource(http, ObjectMapper.getDefault()).revoke(SecretValue.of("ghp_abc"),
                new SourceSettings("github", null, Map.of()));
        assertEquals(RevokeResult.Status.REQUESTED, result.status());
        assertEquals("POST https://api.github.com/credentials/revoke", http.sent);
        assertEquals("{\"credentials\":[\"ghp_abc\"]}", http.bodySent);

        FixedHttp refused = new FixedHttp(422, Map.of(), "{\"message\":\"Validation Failed\"}");
        RevokeResult failed = new GitHubSource(refused, ObjectMapper.getDefault()).revoke(SecretValue.of("x"),
                new SourceSettings("github", null, Map.of()));
        assertEquals(RevokeResult.Status.FAILED, failed.status());
        assertEquals("GitHub answered 422: Validation Failed", failed.message());
    }

    @Test
    void unauthorizedMeansTheTokenIsDead() {
        assertEquals(Liveness.DEAD, inspect(401, Map.of(), "{\"message\":\"Bad credentials\"}").liveness());
    }

    @Test
    void aWorkingClassicTokenReportsScopesAndAccount() {
        Inspection i = inspect(200, Map.of("x-oauth-scopes", "read:packages, repo:status"), "{\"login\":\"octocat\"}");
        assertEquals(Liveness.LIVE, i.liveness());
        assertEquals(Optional.of(Set.of("read:packages", "repo:status")), i.grantedScopes());
        assertEquals(Optional.of("octocat"), i.sourceSubject());
    }
}
