package dev.credroster.workload;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The rule every trust policy's required claims must pass, so a policy cannot let in workloads it did not mean to.
 *
 * <p>On a <b>shared issuer</b> (GitHub Actions, gitlab.com, Buildkite), every customer's jobs get tokens from the same
 * issuer, so the policy must pin the owner: a claim naming the GitHub owner, the GitLab top-level namespace or the
 * Buildkite organization with no wildcard in that part. {@code repository=example-org/api} and
 * {@code repository=example-org/*} pass; {@code repository=*}{@code /*} and {@code sub=repo:*} do not.
 *
 * <p>On any other issuer (your own GitLab, Forgejo, Kubernetes cluster), at least one claim must have no wildcard at all.
 */
final class ClaimGuardrail {

    static final String BUILDKITE_ISSUER = "https://agent.buildkite.com";

    /** A claim whose value starts with the owner, and how to find the owner in it. */
    private record OwnerClaim(String claim, String prefix, char end) {
        /** The owner part of the value, or empty when the value does not have this shape. */
        Optional<String> owner(String value) {
            if (!value.startsWith(prefix)) {
                return Optional.empty();
            }
            String rest = value.substring(prefix.length());
            int stop = end == 0 ? -1 : rest.indexOf(end);
            return Optional.of(stop < 0 ? rest : rest.substring(0, stop));
        }
    }

    // GitHub: owner/repo, and sub = repo:owner/repo:...
    private static final List<OwnerClaim> GITHUB = List.of(
            new OwnerClaim("repository_owner", "", (char) 0),
            new OwnerClaim("repository_owner_id", "", (char) 0),
            new OwnerClaim("repository", "", '/'),
            new OwnerClaim("job_workflow_ref", "", '/'),
            new OwnerClaim("sub", "repo:", '/'));

    // GitLab: the top-level group of namespace_path and project_path, and sub = project_path:group/...:...
    private static final List<OwnerClaim> GITLAB = List.of(
            new OwnerClaim("namespace_id", "", (char) 0),
            new OwnerClaim("namespace_path", "", '/'),
            new OwnerClaim("project_path", "", '/'),
            new OwnerClaim("sub", "project_path:", '/'));

    // Buildkite: the organization; sub = organization:<slug>:pipeline:...
    private static final List<OwnerClaim> BUILDKITE = List.of(
            new OwnerClaim("organization_id", "", (char) 0),
            new OwnerClaim("organization_slug", "", (char) 0),
            new OwnerClaim("sub", "organization:", ':'));

    private static final Map<String, List<OwnerClaim>> SHARED = Map.of(
            WorkloadIssuerService.GITHUB_ISSUER, GITHUB,
            WorkloadIssuerService.GITLAB_ISSUER, GITLAB,
            BUILDKITE_ISSUER, BUILDKITE);

    private ClaimGuardrail() {
    }

    /** Why these claims would let in too much for this issuer, or empty when they are specific enough. */
    static Optional<String> problem(String issuer, Map<String, String> claims) {
        List<OwnerClaim> owners = SHARED.get(stripSlash(issuer));
        if (owners != null) {
            boolean pinned = owners.stream().anyMatch(o -> {
                String value = claims.get(o.claim());
                return value != null && o.owner(value).filter(ClaimGuardrail::isSpecific).isPresent();
            });
            if (pinned) {
                return Optional.empty();
            }
            return Optional.of("This issuer is shared by everyone who uses it, so the policy must pin your account: "
                    + example(owners) + ", with no wildcard in the owner part.");
        }
        if (claims.values().stream().anyMatch(ClaimGuardrail::isSpecific)) {
            return Optional.empty();
        }
        return Optional.of("Require at least one claim with no wildcard (for example repository=example-org/api), "
                + "so the issuer alone cannot let a workload in.");
    }

    private static boolean isSpecific(String value) {
        return !value.isBlank() && value.indexOf('*') < 0;
    }

    private static String example(List<OwnerClaim> owners) {
        if (owners == GITHUB) {
            return "repository_owner, repository_owner_id or repository (for example repository=example-org/api)";
        }
        if (owners == GITLAB) {
            return "namespace_id, namespace_path or project_path (for example project_path=example-org/api)";
        }
        return "organization_id or organization_slug";
    }

    private static String stripSlash(String issuer) {
        return issuer.endsWith("/") ? issuer.substring(0, issuer.length() - 1) : issuer;
    }
}
