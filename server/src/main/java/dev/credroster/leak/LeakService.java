package dev.credroster.leak;

import dev.credroster.audit.AuditAction;
import dev.credroster.audit.AuditEvent;
import dev.credroster.audit.AuditService;
import dev.credroster.notification.Notifications;
import dev.credroster.common.CredrosterException;
import dev.credroster.credential.Credential;
import dev.credroster.credential.CredentialRepository;
import dev.credroster.credential.FingerprintService;
import dev.credroster.exchange.DependencyService;
import dev.credroster.exchange.ExchangeToken;
import dev.credroster.exchange.ExchangeTokenService;
import dev.credroster.exchange.TokenStatus;
import dev.credroster.org.OrganizationService;
import dev.credroster.org.OrganizationUser;
import dev.credroster.org.Principal;
import dev.credroster.secretstore.SecretValue;
import dev.credroster.spec.CredentialSpec;
import dev.credroster.spec.CredentialSpecService;
import io.micronaut.core.annotation.Nullable;
import jakarta.inject.Singleton;

import java.time.Clock;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * "This value leaked": finds the credential (in any state, since fingerprints outlive deleted values) or exchange token
 * it is, whose it is, what it can do, and which applications read it, so an admin can revoke and replace it. The value
 * itself is only fingerprinted or hashed for the lookup; it is never stored or logged.
 */
@Singleton
public class LeakService {

    public record CredentialMatch(Credential credential, OrganizationUser owner, @Nullable CredentialSpec spec,
                                  List<DependencyService.Dependent> dependents) {
    }

    public record TokenMatch(ExchangeToken token, OrganizationUser owner, String status) {
    }

    public record Report(List<CredentialMatch> credentials, @Nullable TokenMatch token) {
        public boolean found() {
            return !credentials.isEmpty() || token != null;
        }
    }

    private final FingerprintService fingerprints;
    private final CredentialRepository credentials;
    private final CredentialSpecService specs;
    private final OrganizationService organizations;
    private final DependencyService dependencies;
    private final ExchangeTokenService tokens;
    private final AuditService audit;
    private final Notifications notifications;
    private final Clock clock;

    public LeakService(FingerprintService fingerprints, CredentialRepository credentials, CredentialSpecService specs,
                       OrganizationService organizations, DependencyService dependencies, ExchangeTokenService tokens,
                       AuditService audit, Notifications notifications, Clock clock) {
        this.fingerprints = fingerprints;
        this.credentials = credentials;
        this.specs = specs;
        this.organizations = organizations;
        this.dependencies = dependencies;
        this.tokens = tokens;
        this.audit = audit;
        this.notifications = notifications;
        this.clock = clock;
    }

    public Report lookup(Principal admin, SecretValue value) {
        admin.requireAdmin();
        if (value.reveal().isBlank()) {
            throw CredrosterException.invalid("Paste the value that leaked.");
        }
        var orgId = admin.org().id();
        String fingerprint = fingerprints.fingerprint(value);
        if (fingerprint == null) {
            throw CredrosterException.unavailable("Credroster's own secret store is unavailable, so values cannot be "
                    + "looked up right now. Try again later.");
        }
        List<Credential> found = credentials.findByOrganizationIdAndValueFingerprint(orgId, fingerprint).stream()
                .sorted(Comparator.comparing(Credential::createdAt).reversed()).toList();
        // The same value can match several credentials of one person: look each person, and the specs, up once.
        Map<UUID, CredentialSpec> specsById = found.isEmpty() ? Map.of() : specs.list(orgId).stream()
                .collect(Collectors.toMap(CredentialSpec::id, Function.identity()));
        Map<UUID, OrganizationUser> owners = new HashMap<>();
        Map<UUID, List<DependencyService.SpecUsage>> usageByOwner = new HashMap<>();
        List<CredentialMatch> matches = found.stream().map(c -> {
            OrganizationUser owner = owners.computeIfAbsent(c.userId(), id -> organizations.user(orgId, id));
            List<DependencyService.Dependent> readers = usageByOwner
                    .computeIfAbsent(owner.id(), id -> dependencies.usage(orgId, id)).stream()
                    .filter(u -> u.spec().id().equals(c.specId())).findFirst()
                    .map(DependencyService.SpecUsage::dependents).orElse(List.of());
            return new CredentialMatch(c, owner, specsById.get(c.specId()), readers);
        }).toList();
        TokenMatch token = tokens.findByValue(orgId, value.reveal()).map(t -> new TokenMatch(t,
                organizations.user(orgId, t.userId()), status(t))).orElse(null);
        audit.record(AuditEvent.of(orgId, AuditAction.LEAK_CHECKED).actor(admin.user().id())
                .with("credentialsMatched", matches.size()).with("tokenMatched", token != null)
                .detail(matches.size() + (matches.size() == 1 ? " credential" : " credentials") + ", "
                        + (token == null ? "no" : "1") + " exchange token matched"));
        Report report = new Report(matches, token);
        if (report.found()) {
            notifications.leakReported(orgId, report, admin.user().name());
        }
        return report;
    }

    private String status(ExchangeToken token) {
        if (token.status() == TokenStatus.REVOKED) {
            return "REVOKED";
        }
        return token.expiry().isAfter(clock.instant()) ? "ACTIVE" : "EXPIRED";
    }

}
