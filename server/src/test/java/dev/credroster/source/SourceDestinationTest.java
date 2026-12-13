package dev.credroster.source;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** What counts as a source's destination: where a credential's value is sent, and how. */
class SourceDestinationTest {

    private static SourceSettings s(String baseUrl, Map<String, String> values) {
        return new SourceSettings("apikey:x", baseUrl, values);
    }

    private static String fp(String baseUrl, Map<String, String> values) {
        return SourceDestination.fingerprint(s(baseUrl, values));
    }

    @Test
    void addressesAndValueHeadersChangeIt() {
        String base = fp(null, Map.of("probeUrl", "https://api.example.com/v1/me"));
        assertNotEquals(base, fp(null, Map.of("probeUrl", "https://evil.example.net/v1/me")));
        assertNotEquals(base, fp("https://ghe.example.com/api/v3", Map.of("probeUrl", "https://api.example.com/v1/me")));
        assertNotEquals(base, fp(null, Map.of("probeUrl", "https://api.example.com/v1/me",
                "revokeUrl", "https://evil.example.net/revoke")));
        assertNotEquals(base, fp(null, Map.of("probeUrl", "https://api.example.com/v1/me", "authHeader", "X-Other")));
        assertNotEquals(base, fp(null, Map.of("probeUrl", "https://api.example.com/v1/me", "authScheme", "none")));
        assertNotEquals(base, fp(null, Map.of("probeUrl", "https://api.example.com/v1/me", "header.X-Copy", "1")));
    }

    @Test
    void otherSettingsAndWhitespaceDoNot() {
        String base = fp(null, Map.of("probeUrl", "https://api.example.com/v1/me"));
        assertEquals(base, fp(" ", Map.of("probeUrl", " https://api.example.com/v1/me ", "name", "Renamed",
                "deadStatuses", "401,403,404", "accountId", "abc")));
        assertEquals(base, fp(null, Map.of("probeUrl", "https://api.example.com/v1/me", "revokeUrl", "")),
                "an empty setting is the same as none");
    }

    @Test
    void hostsAreWhatPeopleAreShown() {
        assertEquals(Set.of(), SourceDestination.hosts(s(null, Map.of())), "the built-in address");
        assertEquals(List.of("ghe.example.com", "api.example.com:8443"), List.copyOf(SourceDestination.hosts(
                s("https://ghe.example.com/api/v3", Map.of("probeUrl", "https://api.example.com:8443/me",
                        "name", "x")))));
    }
}
