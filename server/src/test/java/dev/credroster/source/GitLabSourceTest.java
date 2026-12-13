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

class GitLabSourceTest {

    /** Answers every request with one result and records what was asked. */
    static class StubHttp extends SourceHttp {
        final List<String> calls = new ArrayList<>();
        final List<Map<String, String>> headers = new ArrayList<>();
        Result result;

        StubHttp(int status, String body) {
            super(null, new OutboundUrlGuard(true));
            this.result = new Result(status, Map.of(), body);
        }

        @Override
        public Optional<Result> send(String method, String url, Map<String, String> h, String body) {
            calls.add(method + " " + url);
            headers.add(h);
            return Optional.of(result);
        }
    }

    private static GitLabSource source(StubHttp http) {
        return new GitLabSource(http, ObjectMapper.getDefault());
    }

    private static final SourceSettings GITLAB_COM = new SourceSettings("gitlab", null, Map.of());

    @Test
    void aWorkingTokenReportsItsScopesExpiryAndUser() {
        StubHttp http = new StubHttp(200, "{\"id\":42,\"name\":\"ci\",\"revoked\":false,\"active\":true,"
                + "\"scopes\":[\"read_api\",\"read_registry\"],\"user_id\":7,\"expires_at\":\"2027-03-01\"}");
        Inspection i = source(http).inspect(SecretValue.of("glpat-x"), GITLAB_COM);
        assertEquals(Liveness.LIVE, i.liveness());
        assertEquals(Optional.of(Set.of("read_api", "read_registry")), i.grantedScopes());
        assertEquals(Optional.of(Instant.parse("2027-03-01T00:00:00Z")), i.expiresAt());
        assertEquals(Optional.of("user 7"), i.sourceSubject());
        assertEquals("GET https://gitlab.com/api/v4/personal_access_tokens/self", http.calls.get(0));
        assertEquals("glpat-x", http.headers.get(0).get("PRIVATE-TOKEN"));
    }

    @Test
    void revokedOrRefusedTokensAreDeadAndOtherAnswersUnknown() {
        assertEquals(Liveness.DEAD, source(new StubHttp(200, "{\"revoked\":true,\"active\":false,\"scopes\":[]}"))
                .inspect(SecretValue.of("t"), GITLAB_COM).liveness());
        assertEquals(Liveness.DEAD, source(new StubHttp(401, "{\"message\":\"401 Unauthorized\"}"))
                .inspect(SecretValue.of("t"), GITLAB_COM).liveness());
        assertEquals(Liveness.UNKNOWN, source(new StubHttp(503, ""))
                .inspect(SecretValue.of("t"), GITLAB_COM).liveness());
    }

    @Test
    void selfManagedGitLabUsesTheBaseUrl() {
        StubHttp http = new StubHttp(204, "");
        RevokeResult result = source(http).revoke(SecretValue.of("t"),
                new SourceSettings("gitlab", "https://gitlab.example.com/api/v4/", Map.of()));
        assertEquals(RevokeResult.Status.REVOKED, result.status());
        assertEquals("DELETE https://gitlab.example.com/api/v4/personal_access_tokens/self", http.calls.get(0));
    }

    @Test
    void aFailedRevocationSaysWhy() {
        RevokeResult result = source(new StubHttp(400, "")).revoke(SecretValue.of("t"), GITLAB_COM);
        assertEquals(RevokeResult.Status.FAILED, result.status());
        assertTrue(result.message().contains("400"));
    }

    @Test
    void theGuideLinksToGitLabWithTheScopesPrefilled() {
        CredentialSpec spec = new CredentialSpec(UUID.randomUUID(), UUID.randomUUID(), "Registry pull", "registry-pull",
                "gitlab", null, null, "read_registry", false, null, Instant.now(), true, null);
        GuideStep.DeepLink link = (GuideStep.DeepLink) source(new StubHttp(200, "")).guide(spec, GITLAB_COM).get(1);
        assertEquals("https://gitlab.com/-/user_settings/personal_access_tokens?name=Credroster%3A+Registry+pull"
                + "&scopes=read_registry", link.url());
    }

    @Test
    void unknownScopesAreRefused() {
        CredentialSpec spec = new CredentialSpec(UUID.randomUUID(), UUID.randomUUID(), "x", "x", "gitlab", null, null,
                "read_api,write_everything", false, null, Instant.now(), true, null);
        SpecCheck check = source(new StubHttp(200, "")).checkSpec(spec, GITLAB_COM);
        assertFalse(check.valid());
        assertEquals(List.of("unknown GitLab scope: write_everything"), check.problems());
    }
}
