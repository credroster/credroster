package dev.credroster.source;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GitHubSourceTest {

    @Test
    void parsesScopeHeader() {
        assertEquals(Set.of("repo", "read:packages"), GitHubSource.parseScopes("repo, read:packages"));
        assertTrue(GitHubSource.parseScopes("").isEmpty());
    }

    @Test
    void parsesExpiryHeader() {
        assertEquals(Optional.of(Instant.parse("2026-01-02T03:04:05Z")),
                GitHubSource.parseExpiry("2026-01-02 03:04:05 UTC"));
        assertEquals(Optional.empty(), GitHubSource.parseExpiry("tomorrow"));
    }
}
