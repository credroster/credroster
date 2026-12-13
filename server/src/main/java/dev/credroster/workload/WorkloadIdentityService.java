package dev.credroster.workload;

import dev.credroster.audit.AuditAction;
import dev.credroster.audit.AuditEvent;
import com.nimbusds.jwt.JWTClaimsSet;
import dev.credroster.audit.AuditService;
import dev.credroster.common.CredrosterException;
import dev.credroster.org.Organization;
import dev.credroster.org.OrganizationService;
import dev.credroster.org.OrganizationUser;
import dev.credroster.org.Principal;
import dev.credroster.source.OutboundUrlGuard;
import dev.credroster.spec.CredentialSpecService;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.serde.ObjectMapper;
import io.micronaut.transaction.annotation.Transactional;
import jakarta.inject.Singleton;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Workload identity: trust policies, and authenticating a workload by its OIDC token. A workload (a CI job, a pod, an
 * agent with a platform identity) reads credentials by presenting its platform's token on each call, with no stored
 * secret and nothing issued in exchange: the token is verified and matched to a policy every time, so disabling a policy
 * or deactivating its identity takes effect at once, and access never outlives the token.
 *
 * <p>A policy names an issuer, an audience, and claims that must match. Because issuers such as GitHub Actions are shared
 * by everyone who uses them, every policy needs at least one specific claim (for example the repository); a policy
 * that only checks the issuer would let any repository in.
 */
@Singleton
public class WorkloadIdentityService {

    private static final Logger LOG = LoggerFactory.getLogger(WorkloadIdentityService.class);
    /** The longest maximum token age a policy may set. */
    static final Duration MAX_TOKEN_AGE_LIMIT = Duration.ofDays(1);

    public record Input(@Nullable String name, @Nullable String issuer, @Nullable String audience,
                        @Nullable Map<String, String> claims, @Nullable UUID userId, @Nullable Set<UUID> specIds,
                        @Nullable Long maxTokenAgeMinutes, boolean enabled) {
    }

    /** A workload whose token was verified and matched to a policy. */
    public record Authorized(WorkloadTrust policy, JWTClaimsSet claims, OrganizationUser user) {
    }

    private final WorkloadTrustRepository policies;
    private final OidcTokenVerifier verifier;
    private final OrganizationService organizations;
    private final CredentialSpecService specs;
    private final OutboundUrlGuard guard;
    private final AuditService audit;
    private final ObjectMapper json;
    private final Clock clock;

    public WorkloadIdentityService(WorkloadTrustRepository policies, OidcTokenVerifier verifier,
                                   OrganizationService organizations,
                                   CredentialSpecService specs, OutboundUrlGuard guard, AuditService audit,
                                   ObjectMapper json, Clock clock) {
        this.policies = policies;
        this.verifier = verifier;
        this.organizations = organizations;
        this.specs = specs;
        this.guard = guard;
        this.audit = audit;
        this.json = json;
        this.clock = clock;
    }

    // ---- authenticating a workload ----

    /**
     * Verifies a workload's OIDC token and finds the one trust policy it matches. Refuses with 401 when the token cannot be
     * trusted, 403 when no policy matches it (or the one that does is for an identity that is switched off, or the token
     * is older than the policy allows), and 409 when several match and {@code policyName} does not choose one.
     */
    public Authorized authenticate(Organization org, @Nullable String token, @Nullable String policyName) {
        return authorize(org, verify(org, token), policyName);
    }

    /**
     * Authentication: the token is a valid, unexpired JWT signed by an issuer this organization has an enabled policy
     * for. Returns its verified claims, or throws 401 (no token, untrusted issuer, bad signature, expired). The issuer
     * is checked against the org's policies <em>before</em> verifying, since verifying fetches the issuer's signing
     * keys and an unknown issuer could otherwise point us at an arbitrary URL.
     */
    public JWTClaimsSet verify(Organization org, @Nullable String token) {
        if (token == null || token.isBlank()) {
            throw new CredrosterException(io.micronaut.http.HttpStatus.UNAUTHORIZED, "a workload identity token is required");
        }
        try {
            String issuer = OidcTokenVerifier.unverifiedIssuer(token.trim());
            if (!policies.existsByOrganizationIdAndIssuerAndEnabled(org.id(), issuer, true)) {
                if (LOG.isDebugEnabled()) {
                    List<String> known = policies.findByOrganizationIdOrderByName(org.id()).stream()
                            .map(p -> p.issuer() + (p.enabled() ? "" : " (disabled)")).distinct().toList();
                    LOG.debug("token issuer '{}' matches no enabled policy; issuers in this org: {}", issuer, known);
                }
                throw new OidcTokenVerifier.InvalidToken("no enabled trust policy for issuer " + issuer);
            }
            return verifier.verify(token.trim(), issuer);
        } catch (OidcTokenVerifier.InvalidToken e) {
            LOG.info("workload token refused: {}", e.getMessage());
            throw new CredrosterException(io.micronaut.http.HttpStatus.UNAUTHORIZED,
                    "the workload token is not trusted: " + e.getMessage());
        }
    }

    /**
     * Authorization: match already-verified {@code claims} to one enabled trust policy. {@code policyName} narrows when
     * several match. Throws 403 when none match or the token is older than a matching policy allows, 409 when several
     * still match.
     */
    public Authorized authorize(Organization org, JWTClaimsSet claims, @Nullable String policyName) {
        String issuer = claims.getIssuer();
        // The claims are not secrets (the signed JWT itself is never logged); at debug they show why a request matched
        // or not. getClaims() is the whole claim set the token carried.
        if (LOG.isDebugEnabled()) {
            LOG.debug("workload token verified: issuer={}, audiences={}, claims={}", issuer, claims.getAudience(),
                    claims.getClaims());
        }
        // Narrow to the policies whose audience the token carries: when each identity has its own audience this is just
        // that identity's policies, not every policy on the (shared) issuer. The audience is only a filter here; matches()
        // still checks it against the verified claims, and the claims are what actually authorize.
        List<String> audiences = claims.getAudience() == null ? List.of() : claims.getAudience();
        List<WorkloadTrust> candidates = audiences.isEmpty() ? List.of()
                : policies.findByOrganizationIdAndIssuerAndEnabledAndAudienceIn(org.id(), issuer, true, audiences);
        List<WorkloadTrust> matching = candidates.stream().filter(p -> matches(p, claims))
                .filter(p -> policyName == null || policyName.isBlank() || p.name().equals(policyName.trim()))
                .toList();
        if (matching.isEmpty()) {
            LOG.info("workload token from {} (sub {}) matched no trust policy", issuer, claims.getSubject());
            if (LOG.isDebugEnabled()) {
                if (policyName != null && !policyName.isBlank()) {
                    LOG.debug("a policy name was given: only '{}' was considered", policyName.trim());
                }
                // Every enabled policy on the issuer, so the audience filter above cannot hide the near-miss.
                policies.findByOrganizationIdAndIssuerAndEnabled(org.id(), issuer, true).forEach(p ->
                        LOG.debug("  policy '{}' (audience={}, requires {}) did not match: {}", p.name(), p.audience(),
                                claimMap(p), mismatchReason(p, claims)));
            }
            throw CredrosterException.forbidden("no trust policy matches this token's audience and claims");
        }
        Instant now = clock.instant();
        List<WorkloadTrust> current = matching.stream().filter(p -> youngEnough(p, claims, now)).toList();
        if (current.isEmpty()) {
            long limit = matching.stream().map(p -> p.maxTokenAge().orElseThrow().toMinutes()).min(Long::compare)
                    .orElse(0L);
            throw CredrosterException.forbidden("the token is older than the matching trust policy allows (at most "
                    + limit + (limit == 1 ? " minute" : " minutes") + " since it was issued): ask the platform for a "
                    + "fresh one");
        }
        if (current.size() > 1) {
            throw CredrosterException.conflict("several trust policies match this token ("
                    + String.join(", ", current.stream().map(WorkloadTrust::name).toList())
                    + "); choose one with policy");
        }
        WorkloadTrust policy = current.get(0);
        OrganizationUser user = organizations.user(org.id(), policy.userId());
        if (!user.isActive()) {
            throw CredrosterException.forbidden("user is deactivated");
        }
        return new Authorized(policy, claims, user);
    }

    /** A policy with a maximum token age refuses tokens issued longer ago than that, or with no issue time. */
    static boolean youngEnough(WorkloadTrust policy, JWTClaimsSet claims, Instant now) {
        Optional<Duration> max = policy.maxTokenAge();
        if (max.isEmpty()) {
            return true;
        }
        return claims.getIssueTime() != null && !claims.getIssueTime().toInstant().plus(max.get()).isBefore(now);
    }

    /** The first check a policy fails against a token, for debug logging, or {@code "matches"} when it passes. */
    private String mismatchReason(WorkloadTrust policy, JWTClaimsSet claims) {
        List<String> audiences = claims.getAudience() == null ? List.of() : claims.getAudience();
        if (!audiences.contains(policy.audience())) {
            return "audience '" + policy.audience() + "' is not in the token's aud " + audiences;
        }
        for (Map.Entry<String, String> required : claimMap(policy).entrySet()) {
            Object actual = claims.getClaim(required.getKey());
            if (!claimMatches(required.getValue(), actual)) {
                return "claim '" + required.getKey() + "' expected '" + required.getValue() + "' but the token has '"
                        + actual + "'";
            }
        }
        return "matches";
    }

    /** The audience must be among the token's audiences, and every policy claim must match. */
    boolean matches(WorkloadTrust policy, JWTClaimsSet claims) {
        List<String> audiences = claims.getAudience() == null ? List.of() : claims.getAudience();
        if (!audiences.contains(policy.audience())) {
            return false;
        }
        for (Map.Entry<String, String> required : claimMap(policy).entrySet()) {
            if (!claimMatches(required.getValue(), claims.getClaim(required.getKey()))) {
                return false;
            }
        }
        return true;
    }

    /**
     * A required value against the token's claim: exact, or with {@code *} matching any characters. A list claim
     * matches when any element does; numbers and booleans compare as text.
     */
    static boolean claimMatches(String pattern, @Nullable Object actual) {
        if (actual == null) {
            return false;
        }
        if (actual instanceof Collection<?> values) {
            return values.stream().anyMatch(v -> claimMatches(pattern, v));
        }
        return wildcardMatch(pattern, actual.toString());
    }

    /**
     * Whether {@code text} matches a glob {@code pattern} in which {@code *} stands for any run of characters (including
     * none) and every other character is literal. Done without a regex: the pattern's first and last segments are
     * anchored to the start and end of the text and the middle segments are found in order with {@link String#indexOf}.
     * That cannot backtrack, so a token's claim value cannot force catastrophic matching however many wildcards the
     * policy's pattern carries (the regex form could, see security review finding 05).
     */
    static boolean wildcardMatch(String pattern, String text) {
        if (pattern.indexOf('*') < 0) {
            return pattern.equals(text);
        }
        String[] parts = pattern.split("\\*", -1);
        int last = parts.length - 1;
        if (!text.startsWith(parts[0]) || !text.endsWith(parts[last])) {
            return false;
        }
        int from = parts[0].length();
        int end = text.length() - parts[last].length();
        if (from > end) {
            return false; // the required prefix and suffix would overlap
        }
        for (int i = 1; i < last; i++) {
            String segment = parts[i];
            if (segment.isEmpty()) {
                continue; // adjacent wildcards match nothing extra
            }
            int at = text.indexOf(segment, from);
            if (at < 0 || at + segment.length() > end) {
                return false;
            }
            from = at + segment.length();
        }
        return true;
    }

    // ---- policies ----

    public List<WorkloadTrust> list(Principal admin) {
        admin.requireAdmin();
        return policies.findByOrganizationIdOrderByName(admin.org().id());
    }

    public Map<String, String> claimMap(WorkloadTrust policy) {
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> raw = json.readValue(policy.claims(), Map.class);
            Map<String, String> claims = new LinkedHashMap<>();
            raw.forEach((k, v) -> claims.put(k, String.valueOf(v)));
            return claims;
        } catch (IOException e) {
            throw new IllegalStateException("could not read a trust policy's claims", e);
        }
    }

    @Transactional
    public WorkloadTrust save(Principal admin, @Nullable UUID id, Input in) {
        admin.requireAdmin();
        UUID orgId = admin.org().id();
        WorkloadTrust existing = id == null ? null : policies.findByIdAndOrganizationId(id, orgId)
                .orElseThrow(() -> CredrosterException.notFound("trust policy"));

        String name = in.name() == null ? "" : in.name().trim();
        if (name.isEmpty() || name.length() > 100) {
            throw CredrosterException.invalid("Give the policy a name (up to 100 characters).");
        }
        policies.findByOrganizationIdAndName(orgId, name).filter(p -> existing == null || !p.id().equals(existing.id()))
                .ifPresent(p -> {
                    throw CredrosterException.conflict("A trust policy named " + name + " already exists.");
                });
        String issuer = in.issuer() == null ? "" : in.issuer().trim();
        try {
            guard.check(issuer);
        } catch (IllegalArgumentException e) {
            throw CredrosterException.invalid("Issuer: " + e.getMessage());
        }
        String audience = in.audience() == null ? "" : in.audience().trim();
        if (audience.isEmpty()) {
            throw CredrosterException.invalid("An audience is required: the value the workload asks its issuer to put "
                    + "in the token's aud claim.");
        }
        Map<String, String> claims = new LinkedHashMap<>();
        if (in.claims() != null) {
            in.claims().forEach((k, v) -> {
                if (k != null && !k.isBlank() && v != null && !v.isBlank()) {
                    claims.put(k.trim(), v.trim());
                }
            });
        }
        ClaimGuardrail.problem(issuer, claims).ifPresent(problem -> {
            throw CredrosterException.invalid(problem);
        });
        if (in.userId() == null) {
            throw CredrosterException.invalid("Choose the identity the workload acts as.");
        }
        OrganizationUser user = organizations.user(orgId, in.userId());
        if (!user.isIdentity()) {
            throw CredrosterException.invalid("A workload acts as an identity, not a person.");
        }
        if (in.specIds() == null || in.specIds().isEmpty()) {
            throw CredrosterException.invalid("Choose at least one credential spec.");
        }
        in.specIds().forEach(specId -> specs.getActive(orgId, specId));
        Long maxAgeSeconds = null;
        if (in.maxTokenAgeMinutes() != null) {
            if (in.maxTokenAgeMinutes() < 1 || in.maxTokenAgeMinutes() > MAX_TOKEN_AGE_LIMIT.toMinutes()) {
                throw CredrosterException.invalid("The maximum token age must be between 1 minute and "
                        + MAX_TOKEN_AGE_LIMIT.toMinutes() + " minutes, or empty for no limit.");
            }
            maxAgeSeconds = in.maxTokenAgeMinutes() * 60;
        }
        String claimsJson;
        try {
            claimsJson = json.writeValueAsString(claims);
        } catch (IOException e) {
            throw CredrosterException.invalid("The claims could not be saved.");
        }
        WorkloadTrust policy = new WorkloadTrust(existing == null ? UUID.randomUUID() : existing.id(), orgId, name,
                issuer, audience, claimsJson, user.id(), WorkloadTrust.joinSpecIds(in.specIds()),
                maxAgeSeconds, in.enabled(), existing == null ? clock.instant() : existing.createdAt());
        WorkloadTrust saved = existing == null ? policies.save(policy) : policies.update(policy);
        audit.record(AuditEvent.of(orgId, existing == null ? AuditAction.TRUST_POLICY_CREATED
                        : AuditAction.TRUST_POLICY_UPDATED).actor(admin.user().id()).subject(user.id())
                .target("workload_trust", saved.id()).with("name", name).with("issuer", issuer)
                .with("audience", audience).with("claims", claimsJson)
                .with("maxTokenAgeMinutes", in.maxTokenAgeMinutes()).with("enabled", in.enabled())
                .detail(name + " issuer=" + issuer + " audience=" + audience + " claims=" + claimsJson
                        + " maxTokenAgeMinutes=" + in.maxTokenAgeMinutes() + " enabled=" + in.enabled()));
        return saved;
    }

    /**
     * Other enabled policies a token could match at the same time as this one, so an admin can see a 409-in-waiting.
     * Only policies with the same issuer and audience can match the same token; among those, two overlap unless some
     * shared claim keeps them apart (both an exact value, and different). Different-value wildcards are treated as
     * possibly overlapping, so this errs towards warning.
     */
    public List<String> overlapWarnings(WorkloadTrust policy) {
        if (!policy.enabled()) {
            return List.of();
        }
        Map<String, String> claims = claimMap(policy);
        return policies.findByOrganizationIdAndIssuerAndEnabledAndAudienceIn(policy.organizationId(), policy.issuer(),
                        true, List.of(policy.audience())).stream()
                .filter(p -> !p.id().equals(policy.id()))
                .filter(p -> claimsOverlap(claims, claimMap(p)))
                .map(WorkloadTrust::name)
                .toList();
    }

    /**
     * Each policy's overlap warnings for a whole set of policies (an org's, say), computed in memory with no extra
     * queries: the same (issuer, audience, enabled, claims-overlap) test as {@link #overlapWarnings}, so the list shows
     * exactly what saving one would warn about. A disabled policy, and any policy with no clash, maps to an empty list.
     */
    public Map<UUID, List<String>> overlaps(List<WorkloadTrust> all) {
        List<WorkloadTrust> enabled = all.stream().filter(WorkloadTrust::enabled).toList();
        Map<UUID, Map<String, String>> claims = new LinkedHashMap<>();
        enabled.forEach(p -> claims.put(p.id(), claimMap(p)));
        Map<UUID, List<String>> result = new LinkedHashMap<>();
        for (WorkloadTrust p : all) {
            result.put(p.id(), !p.enabled() ? List.of() : enabled.stream()
                    .filter(o -> !o.id().equals(p.id()))
                    .filter(o -> o.issuer().equals(p.issuer()) && o.audience().equals(p.audience()))
                    .filter(o -> claimsOverlap(claims.get(p.id()), claims.get(o.id())))
                    .map(WorkloadTrust::name)
                    .toList());
        }
        return result;
    }

    /** Whether two claim sets could be satisfied by one token: no shared claim definitively keeps them apart. */
    static boolean claimsOverlap(Map<String, String> a, Map<String, String> b) {
        for (Map.Entry<String, String> e : a.entrySet()) {
            String other = b.get(e.getKey());
            if (other != null && !e.getValue().contains("*") && !other.contains("*") && !e.getValue().equals(other)) {
                return false;
            }
        }
        return true;
    }

    @Transactional
    public void delete(Principal admin, UUID id) {
        admin.requireAdmin();
        WorkloadTrust policy = policies.findByIdAndOrganizationId(id, admin.org().id())
                .orElseThrow(() -> CredrosterException.notFound("trust policy"));
        policies.delete(policy);
        audit.record(AuditEvent.of(admin.org().id(), AuditAction.TRUST_POLICY_DELETED).actor(admin.user().id())
                .subject(policy.userId()).target("workload_trust", id).with("name", policy.name())
                .detail(policy.name()));
    }
}
