package dev.credroster.workload;

import dev.credroster.audit.AuditAction;
import dev.credroster.audit.AuditEvent;
import dev.credroster.audit.AuditService;
import dev.credroster.common.CredrosterException;
import dev.credroster.org.Principal;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.transaction.annotation.Transactional;
import jakarta.inject.Singleton;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * The OIDC issuers an organization has configured for workload trust. Three are always present and read-only: GitHub
 * Actions, GitLab (gitlab.com) and Buildkite; the rest are added by an admin, each a {@code family} and an instance address. The
 * actual issuer URL a token must carry is derived from the family and address ({@link #issuerUrl}), so the same
 * self-hosted address is not retyped on every trust policy.
 *
 * <p>Issuers are a convenience for building policies; a policy still stores its resolved issuer string, so removing an
 * issuer here never changes which tokens an existing policy accepts.
 */
@Singleton
public class WorkloadIssuerService {

    public static final String GITHUB_ISSUER = "https://token.actions.githubusercontent.com";
    public static final String GITLAB_ISSUER = "https://gitlab.com";
    /** Buildkite's agents mint every organization's job tokens from one issuer. */
    public static final String BUILDKITE_ISSUER = "https://agent.buildkite.com";
    static final String GITEA_PATH = "/api/actions/oidc";
    static final String FORGEJO_PATH = "/api/actions";
    /** GitHub Enterprise Server issues Actions tokens from its own host, under /_services/token. */
    static final String GITHUB_ENTERPRISE_PATH = "/_services/token";
    static final Set<String> FAMILIES = Set.of("github", "github-enterprise", "gitlab", "gitea", "forgejo",
            "buildkite", "kubernetes", "generic");
    /** Families whose issuer URL is fixed, so an issuer of theirs has no address. */
    private static final Set<String> FIXED = Set.of("github", "buildkite");
    private static final String BUILDKITE_NAME = "Buildkite";

    /** An issuer as the API presents it: {@code url} is derived, {@code builtIn} ones cannot be edited or removed. */
    public record Configured(String id, String name, String family, @Nullable String baseUrl, String url,
                             boolean builtIn) {
    }

    private final WorkloadIssuerRepository issuers;
    private final AuditService audit;

    public WorkloadIssuerService(WorkloadIssuerRepository issuers, AuditService audit) {
        this.issuers = issuers;
        this.audit = audit;
    }

    /** The real issuer URL a token's {@code iss} must equal, from a family and an instance address. */
    public static String issuerUrl(String family, @Nullable String baseUrl) {
        String base = baseUrl == null ? "" : baseUrl.trim().replaceAll("/+$", "");
        return switch (family) {
            case "github" -> GITHUB_ISSUER;
            case "buildkite" -> BUILDKITE_ISSUER;
            case "github-enterprise" -> base + GITHUB_ENTERPRISE_PATH;
            case "gitlab" -> base.isEmpty() ? GITLAB_ISSUER : base;
            case "gitea" -> base + GITEA_PATH;
            case "forgejo" -> base + FORGEJO_PATH;
            // kubernetes and generic: the address is the issuer exactly as the token carries it.
            default -> base;
        };
    }

    /**
     * The built-in issuers, then the organization's own, each with its derived URL. Buildkite became built in later, so
     * an organization that already added its own issuer named Buildkite keeps that one, and the built-in is left out
     * rather than shadow it (the admin API finds issuers by name).
     */
    public List<Configured> list(Principal admin) {
        admin.requireAdmin();
        List<WorkloadIssuer> own = issuers.findByOrganizationIdOrderByName(admin.org().id());
        List<Configured> all = new ArrayList<>();
        all.add(new Configured("github", "GitHub Actions", "github", null, GITHUB_ISSUER, true));
        all.add(new Configured("gitlab", "GitLab CI (gitlab.com)", "gitlab", null, GITLAB_ISSUER, true));
        if (own.stream().noneMatch(i -> i.name().equalsIgnoreCase(BUILDKITE_NAME))) {
            all.add(new Configured("buildkite", BUILDKITE_NAME, "buildkite", null, BUILDKITE_ISSUER, true));
        }
        own.forEach(i -> all.add(new Configured(i.id().toString(), i.name(), i.family(), i.baseUrl(),
                issuerUrl(i.family(), i.baseUrl()), false)));
        return all;
    }

    @Transactional
    public Configured create(Principal admin, @Nullable String name, @Nullable String family,
                             @Nullable String baseUrl) {
        admin.requireAdmin();
        UUID orgId = admin.org().id();
        String trimmedName = name == null ? "" : name.trim();
        if (trimmedName.isEmpty() || trimmedName.length() > 100) {
            throw CredrosterException.invalid("Give the issuer a name (up to 100 characters).");
        }
        if (trimmedName.equalsIgnoreCase("GitHub Actions") || trimmedName.equalsIgnoreCase("GitLab CI (gitlab.com)")
                || trimmedName.equalsIgnoreCase(BUILDKITE_NAME)) {
            throw CredrosterException.conflict("That name is reserved for a built-in issuer.");
        }
        issuers.findByOrganizationIdAndName(orgId, trimmedName).ifPresent(i -> {
            throw CredrosterException.conflict("An issuer named " + trimmedName + " already exists.");
        });
        String fam = family == null ? "" : family.trim().toLowerCase(java.util.Locale.ROOT);
        if (!FAMILIES.contains(fam)) {
            throw CredrosterException.invalid("Choose a platform: github, github-enterprise, gitlab, gitea, forgejo, "
                    + "buildkite, kubernetes or generic.");
        }
        String base = baseUrl == null ? "" : baseUrl.trim().replaceAll("/+$", "");
        // github's and buildkite's issuers are fixed; every other family needs an address to build the issuer from.
        if (!FIXED.contains(fam) && !base.matches("^https?://[^/\\s]+.*")) {
            throw CredrosterException.invalid("Give the instance address, for example https://gitea.example.com.");
        }
        WorkloadIssuer saved = issuers.save(new WorkloadIssuer(UUID.randomUUID(), orgId, trimmedName, fam,
                FIXED.contains(fam) ? null : base));
        audit.record(AuditEvent.of(orgId, AuditAction.WORKLOAD_ISSUER_CREATED).actor(admin.user().id())
                .target("workload_issuer", saved.id()).with("name", trimmedName).with("family", fam)
                .with("url", issuerUrl(fam, base))
                .detail(trimmedName + " family=" + fam + " url=" + issuerUrl(fam, base)));
        return new Configured(saved.id().toString(), saved.name(), saved.family(), saved.baseUrl(),
                issuerUrl(saved.family(), saved.baseUrl()), false);
    }

    @Transactional
    public void delete(Principal admin, UUID id) {
        admin.requireAdmin();
        WorkloadIssuer issuer = issuers.findByIdAndOrganizationId(id, admin.org().id())
                .orElseThrow(() -> CredrosterException.notFound("issuer"));
        issuers.delete(issuer);
        audit.record(AuditEvent.of(admin.org().id(), AuditAction.WORKLOAD_ISSUER_DELETED).actor(admin.user().id())
                .target("workload_issuer", id).with("name", issuer.name()).detail(issuer.name()));
    }
}
