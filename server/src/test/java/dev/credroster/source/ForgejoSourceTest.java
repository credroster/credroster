package dev.credroster.source;

import dev.credroster.secretstore.SecretValue;
import dev.credroster.spec.CredentialSpec;
import io.micronaut.serde.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Forgejo shares Gitea's API and {@link GiteaFamilySource}, so {@link GiteaSourceTest} covers the shared behaviour;
 * these tests pin down what is Forgejo's own: its id, default instance, and that — unlike Gitea — it reads and verifies
 * a token's scopes, falling back to attested when it cannot.
 */
class ForgejoSourceTest {

    /** Answers by URL suffix (so {@code /user} and {@code /users/alice/tokens} get different replies). */
    static class RouteHttp extends SourceHttp {
        final List<String> calls = new ArrayList<>();
        private final Map<String, Result> routes = new LinkedHashMap<>();

        RouteHttp() {
            super(null, new OutboundUrlGuard(true));
        }

        RouteHttp on(String urlSuffix, int status, String body) {
            routes.put(urlSuffix, new Result(status, Map.of(), body));
            return this;
        }

        @Override
        public Optional<Result> send(String method, String url, Map<String, String> headers, String body) {
            calls.add(method + " " + url);
            return routes.entrySet().stream().filter(e -> url.endsWith(e.getKey())).map(Map.Entry::getValue)
                    .findFirst().or(() -> Optional.of(new Result(404, Map.of(), "")));
        }
    }

    private static ForgejoSource source(SourceHttp http) {
        return new ForgejoSource(http, ObjectMapper.getDefault());
    }

    private static SourceSettings settings(String baseUrl) {
        return new SourceSettings("forgejo", baseUrl, Map.of());
    }

    private static CredentialSpec spec(String scopes) {
        return spec(scopes, false);
    }

    private static CredentialSpec spec(String scopes, boolean allowUnverified) {
        return new CredentialSpec(UUID.randomUUID(), UUID.randomUUID(), "n", "k", "forgejo", null, null, scopes,
                allowUnverified, null, Instant.EPOCH, true, null);
    }

    @Test
    void itVerifiesScopesButStillCannotReadExpiryOrRevoke() {
        ForgejoSource forgejo = source(new GiteaSourceTest.StubHttp(204, ""));
        assertEquals("forgejo", forgejo.descriptor().id());
        assertEquals("Forgejo", forgejo.descriptor().displayName());
        assertEquals(CredentialKind.PAT, forgejo.descriptor().kind());
        assertTrue(forgejo.descriptor().supports(Capability.INTROSPECT_SCOPES));
        assertFalse(forgejo.descriptor().supports(Capability.READ_EXPIRY));
        assertFalse(forgejo.descriptor().supports(Capability.REVOKE));
        assertFalse(forgejo.descriptor().knownScopes().isEmpty());
        assertFalse(forgejo.canRevoke(settings(null)));
        assertEquals(RevokeResult.Status.UNSUPPORTED, forgejo.revoke(SecretValue.of("t"), settings(null)).status());
    }

    @Test
    void aWorkingTokenHasItsAccountAndItsScopesReadFromTheTokenList() {
        RouteHttp http = new RouteHttp()
                .on("/user", 200, "{\"id\":7,\"login\":\"alice\"}")
                .on("/users/alice/tokens", 200, "[{\"id\":1,\"name\":\"other\",\"token_last_eight\":\"ffffffff\","
                        + "\"scopes\":[\"all\"]},{\"id\":2,\"name\":\"ci\",\"token_last_eight\":\"89abcdef\","
                        + "\"scopes\":[\"write:repository\",\"read:repository\"]}]");
        Inspection i = source(http).inspect(SecretValue.of("gto_0123456789abcdef"), settings("https://forgejo.example.com"));
        assertEquals(Liveness.LIVE, i.liveness());
        assertEquals(Optional.of("user 7"), i.sourceSubject());
        assertEquals(Optional.of("alice"), i.sourceAccountName(), "the login, shown next to the id");
        // read:repository is folded into write:repository, matching how Forgejo stores and reports it.
        assertEquals(Optional.of(Set.of("write:repository")), i.grantedScopes());
        assertEquals("GET https://forgejo.example.com/api/v1/user", http.calls.get(0));
        assertEquals("GET https://forgejo.example.com/api/v1/users/alice/tokens", http.calls.get(1));
        // The whole point: the credential verifies against a spec that asks for exactly that.
        assertEquals(Verdict.VERIFIED, VerdictEvaluator.evaluate(Set.of("write:repository"), i));
        assertEquals(Verdict.VIOLATION, VerdictEvaluator.evaluate(Set.of("write:repository", "write:user"), i));
    }

    @Test
    void whenTheTokenListIsRefusedTheScopesAreUnknownSoItFallsBackToAttested() {
        // An older Forgejo still wants the owner's password to list tokens, or the token lacks the scope: 403.
        RouteHttp http = new RouteHttp()
                .on("/user", 200, "{\"id\":7,\"login\":\"alice\"}")
                .on("/users/alice/tokens", 403, "{\"message\":\"token does not have at least one of required scope(s)\"}");
        Inspection i = source(http).inspect(SecretValue.of("gto_0123456789abcdef"), settings(null));
        assertEquals(Liveness.LIVE, i.liveness());
        assertTrue(i.grantedScopes().isEmpty());
        assertEquals(Verdict.UNVERIFIABLE, VerdictEvaluator.evaluate(Set.of("write:repository"), i));
    }

    @Test
    void whenNoListedTokenMatchesTheScopesAreUnknown() {
        RouteHttp http = new RouteHttp()
                .on("/user", 200, "{\"id\":7,\"login\":\"alice\"}")
                .on("/users/alice/tokens", 200, "[{\"token_last_eight\":\"ffffffff\",\"scopes\":[\"all\"]}]");
        Inspection i = source(http).inspect(SecretValue.of("gto_0123456789abcdef"), settings(null));
        assertTrue(i.grantedScopes().isEmpty());
    }

    @Test
    void aTokenWithoutReadUserIsLiveButHasNoAccountAndNoScopes() {
        // 403 on /user means valid-but-lacks-read:user; there is nothing to introspect.
        RouteHttp http = new RouteHttp().on("/user", 403, "{\"message\":\"token does not have at least one of "
                + "required scope(s): [read:user]\"}");
        Inspection i = source(http).inspect(SecretValue.of("tok"), settings(null));
        assertEquals(Liveness.LIVE, i.liveness());
        assertTrue(i.sourceSubject().isEmpty());
        assertTrue(i.grantedScopes().isEmpty());
        assertEquals(1, http.calls.size(), "no token list is attempted without a login");
    }

    @Test
    void anEmptyBaseUrlDefaultsToCodeberg() {
        for (String base : new String[] {null, ""}) {
            RouteHttp http = new RouteHttp().on("/user", 401, "");
            source(http).inspect(SecretValue.of("t"), settings(base));
            assertEquals("GET https://codeberg.org/api/v1/user", http.calls.get(0));
        }
    }

    @Test
    void checkSpecAcceptsCanonicalScopesAndRejectsRedundantOrUnknownOnes() {
        ForgejoSource forgejo = source(new GiteaSourceTest.StubHttp(200, "{}"));
        assertTrue(forgejo.checkSpec(spec("write:repository,read:package,read:user"), settings(null)).valid());
        assertTrue(forgejo.checkSpec(spec("write:user"), settings(null)).valid());
        assertTrue(forgejo.checkSpec(spec("all"), settings(null)).valid());

        SpecCheck redundant = forgejo.checkSpec(spec("write:repository,read:repository"), settings(null));
        assertFalse(redundant.valid());
        assertTrue(redundant.problems().get(0).contains("write:repository"), redundant.problems().toString());

        SpecCheck unknown = forgejo.checkSpec(spec("repo"), settings(null));
        assertFalse(unknown.valid());
        assertTrue(unknown.problems().get(0).contains("unknown Forgejo scope: repo"), unknown.problems().toString());
    }

    @Test
    void aVerifiedSpecWithoutReadUserIsRefusedBecauseNoTokenCouldPass() {
        ForgejoSource forgejo = source(new GiteaSourceTest.StubHttp(200, "{}"));
        for (String scopes : new String[] {"read:package", ""}) {
            SpecCheck check = forgejo.checkSpec(spec(scopes), settings(null));
            assertFalse(check.valid(), scopes);
            assertTrue(check.problems().get(0).contains("read:user"), check.problems().toString());
        }
        assertTrue(forgejo.checkSpec(spec("read:package", true), settings(null)).valid(),
                "an attested spec does not need read:user");
    }

    @Test
    void aTokenWithoutReadUserSaysSo() {
        RouteHttp http = new RouteHttp().on("/user", 403, "{\"message\":\"token does not have at least one of "
                + "required scope(s): [read:user]\"}");
        assertTrue(source(http).inspect(SecretValue.of("tok"), settings(null)).note().contains("read:user"));
    }

    @Test
    void theGuideNamesForgejoItsScopesAndLinksToTheInstancesTokenPage() {
        List<GuideStep> steps = source(new GiteaSourceTest.StubHttp(200, "{}"))
                .guide(spec("write:repository"), settings("https://forgejo.example.com"));
        assertTrue(steps.stream().anyMatch(s -> s instanceof GuideStep.DeepLink d
                && d.url().equals("https://forgejo.example.com/user/settings/applications")), steps.toString());
        assertTrue(steps.stream().anyMatch(s -> s instanceof GuideStep.Instructions ins
                && ins.text().contains("Forgejo") && ins.text().contains("write:repository")), steps.toString());
    }
}
