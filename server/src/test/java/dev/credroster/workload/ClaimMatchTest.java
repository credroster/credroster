package dev.credroster.workload;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ClaimMatchTest {

    @Test
    void exactWildcardListAndNonTextClaims() {
        assertTrue(WorkloadIdentityService.claimMatches("acme/api", "acme/api"));
        assertFalse(WorkloadIdentityService.claimMatches("acme/api", "acme/api-fork"));
        assertTrue(WorkloadIdentityService.claimMatches("refs/heads/*", "refs/heads/main"));
        assertFalse(WorkloadIdentityService.claimMatches("refs/heads/*", "refs/tags/v1"));
        assertTrue(WorkloadIdentityService.claimMatches("a.b", "a.b"));
        assertFalse(WorkloadIdentityService.claimMatches("a.b", "axb"), "only * is special");
        assertTrue(WorkloadIdentityService.claimMatches("deploy", List.of("build", "deploy")));
        assertTrue(WorkloadIdentityService.claimMatches("true", true));
        assertFalse(WorkloadIdentityService.claimMatches("x", null));
    }

    @Test
    void multipleWildcardsAnchorsAndEdges() {
        assertTrue(WorkloadIdentityService.claimMatches("acme/*/deploy", "acme/api/deploy"));
        assertFalse(WorkloadIdentityService.claimMatches("acme/*/deploy", "acme/api/build"));
        assertTrue(WorkloadIdentityService.claimMatches("a*b*c", "axxbyyc"));
        assertTrue(WorkloadIdentityService.claimMatches("*api*", "acme/api/main"));
        assertFalse(WorkloadIdentityService.claimMatches("*api*", "acme/web/main"));
        assertTrue(WorkloadIdentityService.claimMatches("*", "anything"));
        assertTrue(WorkloadIdentityService.claimMatches("**", ""), "adjacent wildcards still match empty");
        assertTrue(WorkloadIdentityService.claimMatches("a*c", "ac"), "a wildcard may match nothing");
        assertFalse(WorkloadIdentityService.claimMatches("a*a", "a"), "prefix and suffix cannot overlap");
    }

    @Test
    void aWildcardHeavyPatternCannotForceCatastrophicBacktracking() {
        // The old regex form (a .* per wildcard) backtracks exponentially on a long non-matching value; the glob
        // matcher is linear. Both a failing and a passing long input must return promptly.
        String value = "a".repeat(100_000);
        assertTimeoutPreemptively(Duration.ofSeconds(2), () -> {
            assertFalse(WorkloadIdentityService.claimMatches("*".repeat(15) + "x", value), "never ends in x");
            assertTrue(WorkloadIdentityService.claimMatches("a" + "*a".repeat(10), value));
        });
    }

    @Test
    void claimSetsOverlapUnlessASharedClaimKeepsThemApart() {
        // A superset/subset pair overlaps: a token with repository=acme/api on main satisfies both.
        assertTrue(WorkloadIdentityService.claimsOverlap(Map.of("ref", "refs/heads/main"),
                Map.of("repository", "acme/api", "ref", "refs/heads/main")));
        // Different literal values of a shared claim keep them apart.
        assertFalse(WorkloadIdentityService.claimsOverlap(Map.of("repository", "acme/api"),
                Map.of("repository", "acme/web")));
        // Disjoint keys always overlap.
        assertTrue(WorkloadIdentityService.claimsOverlap(Map.of("repository", "acme/api"),
                Map.of("ref", "refs/heads/main")));
        // A wildcard on either side is treated as possibly overlapping.
        assertTrue(WorkloadIdentityService.claimsOverlap(Map.of("repository", "acme/*"),
                Map.of("repository", "acme/api")));
    }
}
