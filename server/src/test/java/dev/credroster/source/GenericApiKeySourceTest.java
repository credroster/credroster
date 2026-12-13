package dev.credroster.source;

import dev.credroster.secretstore.SecretValue;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GenericApiKeySourceTest {

    /** Records the headers of the probe request and answers with a fixed status. */
    static class RecordingHttp extends SourceHttp {
        Map<String, String> sent = Map.of();
        int status = 200;

        RecordingHttp() {
            super(null, new OutboundUrlGuard(true));
        }

        String sentTo;

        @Override
        public Optional<Result> get(String url, Map<String, String> headers) {
            sent = headers;
            return Optional.of(new Result(status, Map.of(), ""));
        }

        @Override
        public Optional<Result> send(String method, String url, Map<String, String> headers, String body) {
            sentTo = method + " " + url;
            sent = headers;
            return Optional.of(new Result(status, Map.of(), ""));
        }
    }

    private Map<String, String> probe(Map<String, String> settings) {
        RecordingHttp http = new RecordingHttp();
        Map<String, String> values = new HashMap<>(settings);
        values.put("probeUrl", "https://api.example.com/check");
        new GenericApiKeySource(http).inspect(SecretValue.of("k-123"), new SourceSettings("apikey", null, values));
        return http.sent;
    }

    @Test
    void sendsABearerTokenByDefault() {
        assertEquals(Map.of("Authorization", "Bearer k-123"), probe(Map.of()));
    }

    @Test
    void anEmptyOrNoneSchemeSendsTheRawKeyInTheChosenHeader() {
        assertEquals(Map.of("DD-API-KEY", "k-123"), probe(Map.of("authHeader", "DD-API-KEY", "authScheme", "")));
        assertEquals(Map.of("X-API-Key", "k-123"), probe(Map.of("authHeader", "X-API-Key", "authScheme", "none")));
    }

    @Test
    void anotherSchemeIsUsedAsGiven() {
        assertEquals(Map.of("Authorization", "Token k-123"), probe(Map.of("authScheme", "Token")));
    }

    @Test
    void fixedHeadersAreSentAlongsideTheKey() {
        assertEquals(Map.of("x-api-key", "k-123", "anthropic-version", "2023-06-01"),
                probe(Map.of("authHeader", "x-api-key", "authScheme", "none", "header.anthropic-version", "2023-06-01")));
    }

    @Test
    void basicAuthEncodesTheValueAsUserAndSecret() {
        assertEquals(Map.of("Authorization", "Basic " + java.util.Base64.getEncoder().encodeToString("k-123".getBytes())),
                probe(Map.of("authScheme", "Basic")));
    }

    @Test
    void aSchemeEndingInEqualsIsJoinedToTheKey() {
        assertEquals(Map.of("Authorization", "Token token=k-123"), probe(Map.of("authScheme", "Token token=")));
    }

    @Test
    void deadStatusesCanBeConfigured() {
        RecordingHttp http = new RecordingHttp();
        http.status = 400;
        Inspection inspection = new GenericApiKeySource(http).inspect(SecretValue.of("k"), new SourceSettings(
                "apikey", null, Map.of("probeUrl", "https://api.example.com/check", "deadStatuses", "400, 401,403")));
        assertEquals(Liveness.DEAD, inspection.liveness());
    }

    @Test
    void everyPresetHasAProbeUrlAndValidSettings() {
        assertTrue(ApiKeyPresets.all().size() >= 20);
        java.util.Set<String> ids = new java.util.HashSet<>();
        for (ApiKeyPresets.Preset p : ApiKeyPresets.all()) {
            assertTrue(ids.add(p.id()), "duplicate preset " + p.id());
            assertTrue(p.id().matches("[a-z0-9]([a-z0-9-]*[a-z0-9])?"), p.id());
            assertTrue(p.settings().get("probeUrl").startsWith("https://"), p.id());
            assertFalse(GenericApiKeySource.deadStatuses(new SourceSettings("apikey", null, p.settings())).isEmpty());
        }
    }

    @Test
    void revokesOnlyWithARevokeUrlUsingTheProbesHeaders() {
        RecordingHttp http = new RecordingHttp();
        GenericApiKeySource source = new GenericApiKeySource(http);
        SourceSettings none = new SourceSettings("apikey", null, Map.of("probeUrl", "https://api.example.com/me"));
        assertFalse(source.canRevoke(none));
        assertEquals(RevokeResult.Status.UNSUPPORTED, source.revoke(SecretValue.of("k"), none).status());

        SourceSettings revocable = new SourceSettings("apikey", null, Map.of("probeUrl",
                "https://api.example.com/me", "revokeUrl", "https://api.example.com/keys/self", "authHeader",
                "X-Api-Key", "authScheme", "none"));
        assertTrue(source.canRevoke(revocable));
        http.status = 204;
        assertEquals(RevokeResult.Status.REVOKED, source.revoke(SecretValue.of("k"), revocable).status());
        assertEquals("DELETE https://api.example.com/keys/self", http.sentTo);
        assertEquals(Map.of("X-Api-Key", "k"), http.sent);

        http.status = 403;
        assertEquals(RevokeResult.Status.FAILED, source.revoke(SecretValue.of("k"), revocable).status());
    }

    @Test
    void statusDecidesLiveness() {
        for (var c : Map.of(200, Liveness.LIVE, 204, Liveness.LIVE, 401, Liveness.DEAD, 403, Liveness.DEAD,
                500, Liveness.UNKNOWN, 429, Liveness.UNKNOWN).entrySet()) {
            RecordingHttp http = new RecordingHttp();
            http.status = c.getKey();
            Inspection inspection = new GenericApiKeySource(http).inspect(SecretValue.of("k"),
                    new SourceSettings("apikey", null, Map.of("probeUrl", "https://api.example.com/check")));
            assertEquals(c.getValue(), inspection.liveness(), "status " + c.getKey());
        }
    }
}
