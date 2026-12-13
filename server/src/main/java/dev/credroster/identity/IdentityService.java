package dev.credroster.identity;

import dev.credroster.common.CredrosterException;
import dev.credroster.credential.Credential;
import dev.credroster.credential.CredentialRepository;
import dev.credroster.credential.CredentialState;
import dev.credroster.exchange.ExchangeToken;
import dev.credroster.exchange.ExchangeTokenRepository;
import dev.credroster.exchange.ExchangeTokenSpec;
import dev.credroster.exchange.ExchangeTokenSpecRepository;
import dev.credroster.exchange.TokenStatus;
import dev.credroster.org.OrganizationService;
import dev.credroster.org.OrganizationUser;
import dev.credroster.org.Principal;
import dev.credroster.org.UserType;
import dev.credroster.spec.CredentialSpec;
import dev.credroster.spec.CredentialSpecService;
import dev.credroster.workload.WorkloadIdentityService;
import dev.credroster.workload.WorkloadTrust;
import dev.credroster.workload.WorkloadTrustRepository;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.transaction.annotation.Transactional;
import jakarta.inject.Singleton;

import java.time.Clock;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Identities: the service identities that own credentials, with the ways to authenticate as them (trust policies for
 * workloads, exchange tokens for applications). An identity is one thing in the model, and many trust policies and tokens
 * can act as it; this service puts that in one place for the web app and for automation, and says what looks wrong.
 *
 * <p>Identities are deactivated, never deleted, so the audit trail and reports always have them.
 */
@Singleton
public class IdentityService {

    /** Something an admin should look at. {@code code} is stable; {@code message} is for people. */
    public record Warning(String code, String message, @Nullable UUID policyId, @Nullable UUID specId) {
    }

    /** An identity and what depends on it. */
    public record Summary(OrganizationUser identity, int credentials, int trustPolicies, int activeTokens,
                          List<Warning> warnings) {
    }

    /** The first way to authenticate as a new identity (the guided flow adds one; more come later). */
    public record TrustInput(@Nullable String name, @Nullable String issuer, @Nullable String audience,
                             @Nullable Map<String, String> claims, @Nullable Set<UUID> specIds,
                             @Nullable Long maxTokenAgeMinutes, boolean enabled) {
    }

    private final OrganizationService organizations;
    private final CredentialRepository credentials;
    private final CredentialSpecService specs;
    private final WorkloadIdentityService workloads;
    private final WorkloadTrustRepository policies;
    private final ExchangeTokenRepository tokens;
    private final ExchangeTokenSpecRepository tokenSpecs;
    private final Clock clock;

    public IdentityService(OrganizationService organizations, CredentialRepository credentials,
                           CredentialSpecService specs, WorkloadIdentityService workloads,
                           WorkloadTrustRepository policies, ExchangeTokenRepository tokens,
                           ExchangeTokenSpecRepository tokenSpecs, Clock clock) {
        this.organizations = organizations;
        this.credentials = credentials;
        this.specs = specs;
        this.workloads = workloads;
        this.policies = policies;
        this.tokens = tokens;
        this.tokenSpecs = tokenSpecs;
        this.clock = clock;
    }

    public List<Summary> list(Principal admin) {
        admin.requireAdmin();
        Map<UUID, CredentialSpec> specsById = specsById(admin);
        return organizations.allUsers(admin.org().id()).stream().filter(u -> u.type() == UserType.IDENTITY)
                .sorted(Comparator.comparing(OrganizationUser::name, String.CASE_INSENSITIVE_ORDER))
                .map(u -> summarize(admin, u, specsById)).toList();
    }

    public Summary get(Principal admin, UUID id) {
        admin.requireAdmin();
        return summarize(admin, identity(admin, id), specsById(admin));
    }

    /**
     * Creates an identity, and when {@code trust} is given its first trust policy, in one transaction: a policy that is
     * not valid leaves nothing behind.
     */
    @Transactional
    public Summary create(Principal admin, @Nullable UUID id, @Nullable String name, @Nullable TrustInput trust) {
        admin.requireAdmin();
        requireFreeName(admin, name, null);
        OrganizationUser identity = organizations.createIdentity(admin, name, id);
        if (trust != null) {
            String policyName = trust.name() == null || trust.name().isBlank() ? identity.name() : trust.name();
            workloads.save(admin, null, new WorkloadIdentityService.Input(policyName, trust.issuer(), trust.audience(),
                    trust.claims(), identity.id(), trust.specIds(), trust.maxTokenAgeMinutes(), trust.enabled()));
        }
        return summarize(admin, identity, specsById(admin));
    }

    @Transactional
    public Summary rename(Principal admin, UUID id, @Nullable String name) {
        admin.requireAdmin();
        OrganizationUser identity = identity(admin, id);
        if (name == null || name.isBlank()) {
            throw CredrosterException.invalid("name is required");
        }
        requireFreeName(admin, name, identity.id());
        organizations.rename(admin, identity.id(), name);
        return summarize(admin, organizations.user(admin.org().id(), id), specsById(admin));
    }

    // ---- what is wrong ----

    private Summary summarize(Principal admin, OrganizationUser identity, Map<UUID, CredentialSpec> specsById) {
        UUID orgId = admin.org().id();
        List<Credential> held = credentials.findByOrganizationIdAndUserIdOrderByCreatedAtDesc(orgId, identity.id());
        Set<UUID> heldSpecs = held.stream()
                .filter(c -> c.state() == CredentialState.ACTIVE || c.state() == CredentialState.DEGRADED)
                .map(Credential::specId).collect(Collectors.toCollection(LinkedHashSet::new));
        List<WorkloadTrust> trusting = policies.findByOrganizationIdAndUserId(orgId, identity.id());
        List<ExchangeToken> live = tokens.findByOrganizationIdAndUserIdOrderByCreatedAtDesc(orgId, identity.id())
                .stream().filter(t -> t.status() != TokenStatus.REVOKED && t.expiry().isAfter(clock.instant()))
                .toList();
        Set<UUID> tokenSpecIds = live.isEmpty() ? Set.of() : tokenSpecs
                .findByExchangeTokenIdIn(live.stream().map(ExchangeToken::id).toList()).stream()
                .map(ExchangeTokenSpec::specId).collect(Collectors.toSet());

        List<Warning> warnings = new ArrayList<>();
        Set<UUID> readable = new HashSet<>(tokenSpecIds);
        for (WorkloadTrust policy : trusting) {
            if (policy.enabled()) {
                readable.addAll(policy.specIdSet());
            }
            for (UUID specId : policy.specIdSet()) {
                if (!heldSpecs.contains(specId)) {
                    warnings.add(new Warning("POLICY_SPEC_NOT_HELD", "Trust policy " + policy.name() + " may read "
                            + specName(specsById, specId) + ", but " + identity.name()
                            + " holds no active credential for it, so a workload gets a 404.", policy.id(), specId));
                }
            }
            if (policy.enabled() && !identity.isActive()) {
                warnings.add(new Warning("POLICY_IDENTITY_OFF", "Trust policy " + policy.name() + " is enabled, but "
                        + identity.name() + " is deactivated, so every read is refused.", policy.id(), null));
            }
        }
        for (UUID specId : heldSpecs) {
            if (!readable.contains(specId)) {
                warnings.add(new Warning("CREDENTIAL_UNREAD", "Nothing can read " + specName(specsById, specId)
                        + ": no enabled trust policy and no active exchange token covers it.", null, specId));
            }
        }
        return new Summary(identity, heldSpecs.size(), trusting.size(), live.size(), warnings);
    }

    private static String specName(Map<UUID, CredentialSpec> specsById, UUID id) {
        CredentialSpec spec = specsById.get(id);
        return spec == null ? "a deleted spec" : spec.name();
    }

    private Map<UUID, CredentialSpec> specsById(Principal admin) {
        return specs.list(admin.org().id()).stream()
                .collect(Collectors.toMap(CredentialSpec::id, Function.identity()));
    }

    private OrganizationUser identity(Principal admin, UUID id) {
        OrganizationUser user = organizations.user(admin.org().id(), id);
        if (user.type() != UserType.IDENTITY) {
            throw CredrosterException.notFound("identity");
        }
        return user;
    }

    private void requireFreeName(Principal admin, @Nullable String name, @Nullable UUID except) {
        if (name == null || name.isBlank()) {
            throw CredrosterException.invalid("name is required");
        }
        boolean taken = organizations.allUsers(admin.org().id()).stream()
                .filter(u -> u.type() == UserType.IDENTITY && !u.id().equals(except))
                .anyMatch(u -> u.name().equalsIgnoreCase(name.trim()));
        if (taken) {
            throw CredrosterException.conflict("An identity named " + name.trim() + " already exists.");
        }
    }
}
