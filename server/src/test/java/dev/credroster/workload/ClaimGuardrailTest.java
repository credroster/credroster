package dev.credroster.workload;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import org.junit.jupiter.api.Test;

/** Finding 2026-12-03/03: wildcards such as {@code *}{@code /*} must not satisfy the "specific claim" rule. */
class ClaimGuardrailTest {

    private static final String GITHUB = WorkloadIssuerService.GITHUB_ISSUER;
    private static final String GITLAB = WorkloadIssuerService.GITLAB_ISSUER;
    private static final String BUILDKITE = WorkloadIssuerService.BUILDKITE_ISSUER;
    private static final String OWN = "https://gitlab.example.com";

    private static boolean ok(String issuer, Map<String, String> claims) {
        return ClaimGuardrail.problem(issuer, claims).isEmpty();
    }

    @Test
    void githubNeedsTheOwnerPinned() {
        assertTrue(ok(GITHUB, Map.of("repository", "example-org/api")));
        assertTrue(ok(GITHUB, Map.of("repository", "example-org/*")), "any repository of one owner");
        assertTrue(ok(GITHUB, Map.of("repository_owner", "example-org", "ref", "refs/heads/*")));
        assertTrue(ok(GITHUB, Map.of("repository_owner_id", "1234567")));
        assertTrue(ok(GITHUB, Map.of("sub", "repo:example-org/api:ref:refs/heads/main")));
        assertTrue(ok(GITHUB + "/", Map.of("repository", "example-org/api")), "a trailing slash is the same issuer");

        assertFalse(ok(GITHUB, Map.of("repository", "*/*")));
        assertFalse(ok(GITHUB, Map.of("repository", "*a*/api")), "a wildcard in the owner part");
        assertFalse(ok(GITHUB, Map.of("sub", "repo:*")));
        assertFalse(ok(GITHUB, Map.of("repository_owner", "*a*")));
        assertFalse(ok(GITHUB, Map.of("ref", "refs/heads/main")), "a specific claim that does not pin the owner");
        assertFalse(ok(GITHUB, Map.of("workflow", "deploy")));
        assertFalse(ok(GITHUB, Map.of()));
    }

    @Test
    void gitlabComNeedsTheTopLevelGroupPinned() {
        assertTrue(ok(GITLAB, Map.of("project_path", "example-org/api")));
        assertTrue(ok(GITLAB, Map.of("namespace_path", "example-org/team")));
        assertTrue(ok(GITLAB, Map.of("namespace_id", "42")));
        assertTrue(ok(GITLAB, Map.of("sub", "project_path:example-org/api:ref_type:branch:ref:main")));

        assertFalse(ok(GITLAB, Map.of("project_path", "*/*")));
        assertFalse(ok(GITLAB, Map.of("namespace_path", "*")));
        assertFalse(ok(GITLAB, Map.of("ref", "main", "ref_protected", "true")));
    }

    @Test
    void buildkiteNeedsTheOrganizationPinned() {
        assertTrue(ok(BUILDKITE, Map.of("organization_slug", "example", "pipeline_slug", "deploy")));
        assertTrue(ok(BUILDKITE, Map.of("sub", "organization:example:pipeline:deploy:ref:refs/heads/main")));

        assertFalse(ok(BUILDKITE, Map.of("pipeline_slug", "deploy")), "pipeline slugs are not unique across organizations");
        assertFalse(ok(BUILDKITE, Map.of("organization_slug", "ex*")));
    }

    @Test
    void anOwnIssuerNeedsOneClaimWithoutAWildcard() {
        assertTrue(ok(OWN, Map.of("project_path", "team/api")));
        assertTrue(ok(OWN, Map.of("project_path", "team/*", "ref", "main")));

        assertFalse(ok(OWN, Map.of("project_path", "team/*")), "every claim has a wildcard");
        assertFalse(ok(OWN, Map.of("sub", "*")));
        assertFalse(ok(OWN, Map.of()));
    }
}
