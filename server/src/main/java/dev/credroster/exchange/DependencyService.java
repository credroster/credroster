package dev.credroster.exchange;

import dev.credroster.credential.Credential;
import dev.credroster.credential.CredentialRepository;
import dev.credroster.credential.CredentialState;
import dev.credroster.org.OrganizationService;
import dev.credroster.org.OrganizationUser;
import dev.credroster.org.Principal;
import dev.credroster.spec.CredentialSpec;
import dev.credroster.spec.CredentialSpecService;
import dev.credroster.workload.WorkloadTrust;
import dev.credroster.workload.WorkloadTrustRepository;
import io.micronaut.core.annotation.Nullable;
import jakarta.inject.Singleton;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Who depends on what. An application depends on a person's credential for a spec when one of that person's exchange
 * tokens covers the spec: revoking the credential, or the person leaving, stops that application reading it. Built
 * from tokens and the audit log of reads; nothing new is stored.
 */
@Singleton
public class DependencyService {

    /** How far back "recent reads" counts. */
    public static final Duration RECENT = Duration.ofDays(30);

    /** What reads a spec: an application with an exchange token, or workloads let in by one trust policy. */
    public enum Kind {
        TOKEN,
        WORKLOAD
    }

    /**
     * Something reading a spec. For a token, {@code id} is the exchange token, its status is ACTIVE, EXPIRED or REVOKED,
     * and it has an expiry. For a workload, {@code id} is the trust policy, its status is ACTIVE or DISABLED, and it has no
     * expiry: each workload's own token ends its access.
     */
    public record Dependent(UUID id, Kind kind, String application, String status, @Nullable Instant expiry,
                            @Nullable Instant lastReadAt, long recentReads) {
        public boolean active() {
            return "ACTIVE".equals(status);
        }
    }

    /** One spec a person holds (or that their tokens cover), its current credential, and who reads it. */
    public record SpecUsage(CredentialSpec spec, @Nullable Credential current, List<Dependent> dependents) {
    }

    /** Everything that depends on one person. */
    public record PersonImpact(OrganizationUser user, List<SpecUsage> specs, Set<String> applications,
                               Set<String> sourceAccounts, long activeTokens) {
    }

    private final ExchangeTokenRepository tokens;
    private final ExchangeTokenSpecRepository tokenSpecs;
    private final WorkloadTrustRepository policies;
    private final TokenReadsRepository reads;
    private final CredentialRepository credentials;
    private final CredentialSpecService specs;
    private final OrganizationService organizations;
    private final Clock clock;

    public DependencyService(ExchangeTokenRepository tokens, ExchangeTokenSpecRepository tokenSpecs,
                             WorkloadTrustRepository policies, TokenReadsRepository reads, CredentialRepository credentials,
                             CredentialSpecService specs, OrganizationService organizations, Clock clock) {
        this.tokens = tokens;
        this.tokenSpecs = tokenSpecs;
        this.policies = policies;
        this.reads = reads;
        this.credentials = credentials;
        this.specs = specs;
        this.organizations = organizations;
        this.clock = clock;
    }

    /**
     * Per spec, the applications reading a person's credentials: what the credentials page shows. {@code userId} must
     * already be one the caller may see (the person themselves, or an identity for an admin).
     */
    public List<SpecUsage> usage(UUID organizationId, UUID userId) {
        Map<UUID, CredentialSpec> specsById = specs.list(organizationId).stream()
                .collect(Collectors.toMap(CredentialSpec::id, Function.identity()));
        List<Credential> held = credentials.findByOrganizationIdAndUserIdOrderByCreatedAtDesc(organizationId, userId);
        Map<UUID, Credential> currentBySpec = new HashMap<>();
        for (Credential c : held) {
            // Newest first: the first active or degraded value per spec is the current one.
            if (c.state() == CredentialState.ACTIVE || c.state() == CredentialState.DEGRADED) {
                currentBySpec.putIfAbsent(c.specId(), c);
            }
        }
        Map<UUID, List<Dependent>> dependents = dependentsBySpec(organizationId, userId);

        Set<UUID> specIds = new LinkedHashSet<>();
        held.stream().map(Credential::specId).forEach(specIds::add);
        specIds.addAll(dependents.keySet());
        return specIds.stream()
                .filter(specsById::containsKey)
                .map(id -> new SpecUsage(specsById.get(id), currentBySpec.get(id),
                        dependents.getOrDefault(id, List.of())))
                .sorted(Comparator.comparing(u -> u.spec().name(), String.CASE_INSENSITIVE_ORDER))
                .toList();
    }

    /** What would stop working without this person: their credentials, the applications reading them, and accounts. */
    public PersonImpact impact(Principal admin, UUID userId) {
        admin.requireAdmin();
        OrganizationUser user = organizations.user(admin.org().id(), userId);
        List<SpecUsage> usage = usage(admin.org().id(), userId);
        Set<String> applications = new java.util.TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        Set<String> accounts = new java.util.TreeSet<>();
        for (SpecUsage u : usage) {
            u.dependents().stream().filter(Dependent::active).map(Dependent::application).forEach(applications::add);
            if (u.current() != null && u.current().sourceSubject() != null) {
                accounts.add(u.spec().source() + ":" + u.current().sourceAccount());
            }
        }
        long activeTokens = tokens.findByOrganizationIdAndUserIdOrderByCreatedAtDesc(admin.org().id(), userId).stream()
                .filter(t -> "ACTIVE".equals(status(t))).count();
        return new PersonImpact(user, usage, applications, accounts, activeTokens);
    }

    /**
     * What reads the identity's credentials, by spec, with read counts: its exchange tokens, and the trust policies that
     * let workloads in as it (only a shared identity has any).
     */
    private Map<UUID, List<Dependent>> dependentsBySpec(UUID organizationId, UUID userId) {
        Map<UUID, List<Dependent>> bySpec = new HashMap<>();
        addTokens(organizationId, userId, bySpec);
        addWorkloads(organizationId, userId, bySpec);
        // Active ones first, then most recently read.
        bySpec.values().forEach(list -> list.sort(Comparator.comparing((Dependent d) -> !d.active())
                .thenComparing(d -> d.lastReadAt() == null ? Instant.EPOCH : d.lastReadAt(),
                        Comparator.reverseOrder())));
        return bySpec;
    }

    private void addTokens(UUID organizationId, UUID userId, Map<UUID, List<Dependent>> bySpec) {
        List<ExchangeToken> owned = tokens.findByOrganizationIdAndUserIdOrderByCreatedAtDesc(organizationId, userId);
        if (owned.isEmpty()) {
            return;
        }
        Map<String, TokenReads> readsByKey = new HashMap<>();
        for (TokenReads r : reads.readsByToken(organizationId, owned.stream().map(ExchangeToken::id).toList(),
                clock.instant().minus(RECENT))) {
            readsByKey.put(r.exchangeTokenId() + "/" + r.specId(), r);
        }
        // One query for every token's specs, not one per token.
        Map<UUID, List<ExchangeTokenSpec>> coveredByToken = tokenSpecs
                .findByExchangeTokenIdIn(owned.stream().map(ExchangeToken::id).toList()).stream()
                .collect(Collectors.groupingBy(ExchangeTokenSpec::exchangeTokenId));
        for (ExchangeToken token : owned) {
            for (ExchangeTokenSpec covered : coveredByToken.getOrDefault(token.id(), List.of())) {
                TokenReads r = readsByKey.get(token.id() + "/" + covered.specId());
                bySpec.computeIfAbsent(covered.specId(), k -> new ArrayList<>()).add(new Dependent(token.id(),
                        Kind.TOKEN, token.application(), status(token), token.expiry(), r == null ? null : r.lastReadAt(),
                        r == null ? 0 : r.recentReads()));
            }
        }
    }

    private void addWorkloads(UUID organizationId, UUID userId, Map<UUID, List<Dependent>> bySpec) {
        List<WorkloadTrust> trusting = policies.findByOrganizationIdAndUserId(organizationId, userId);
        if (trusting.isEmpty()) {
            return;
        }
        Map<String, PolicyReads> readsByKey = new HashMap<>();
        for (PolicyReads r : reads.readsByPolicy(organizationId, trusting.stream().map(WorkloadTrust::id).toList(),
                clock.instant().minus(RECENT))) {
            readsByKey.put(r.workloadTrustId() + "/" + r.specId(), r);
        }
        for (WorkloadTrust policy : trusting) {
            for (UUID specId : policy.specIdSet()) {
                PolicyReads r = readsByKey.get(policy.id() + "/" + specId);
                bySpec.computeIfAbsent(specId, k -> new ArrayList<>()).add(new Dependent(policy.id(), Kind.WORKLOAD,
                        "workload: " + policy.name(), policy.enabled() ? "ACTIVE" : "DISABLED", null,
                        r == null ? null : r.lastReadAt(), r == null ? 0 : r.recentReads()));
            }
        }
    }

    private String status(ExchangeToken token) {
        if (token.status() == TokenStatus.REVOKED) {
            return "REVOKED";
        }
        return token.expiry().isAfter(clock.instant()) ? "ACTIVE" : "EXPIRED";
    }
}
