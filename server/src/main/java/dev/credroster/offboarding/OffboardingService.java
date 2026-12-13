package dev.credroster.offboarding;

import dev.credroster.audit.AuditAction;
import dev.credroster.audit.AuditEvent;
import dev.credroster.audit.AuditService;
import dev.credroster.notification.Notifications;
import dev.credroster.common.CredrosterException;
import dev.credroster.credential.Credential;
import dev.credroster.credential.CredentialRepository;
import dev.credroster.credential.CredentialService;
import dev.credroster.credential.CredentialState;
import dev.credroster.exchange.DependencyService;
import dev.credroster.exchange.ExchangeToken;
import dev.credroster.exchange.ExchangeTokenRepository;
import dev.credroster.exchange.ExchangeTokenService;
import dev.credroster.exchange.TokenStatus;
import dev.credroster.org.OrganizationService;
import dev.credroster.org.OrganizationUser;
import dev.credroster.org.Principal;
import dev.credroster.org.UserStatus;
import dev.credroster.spec.CredentialSpec;
import dev.credroster.spec.CredentialSpecService;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.serde.ObjectMapper;
import jakarta.inject.Singleton;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Offboards a person in one action: their access ends, their exchange tokens and credentials are revoked (at the
 * source too where it can be), and a report says what happened to each and which applications need a new owner.
 *
 * <p>Order matters. The impact is taken first, before anything changes. Then the person is deactivated, which already
 * stops their exchange tokens and their sign-in. Then tokens and credentials are revoked one by one; a failure on one
 * is recorded and does not stop the rest.
 */
@Singleton
public class OffboardingService {

    private static final Logger LOG = LoggerFactory.getLogger(OffboardingService.class);

    /** States whose values still exist and need revoking. */
    private static final Set<CredentialState> LIVE = Set.of(CredentialState.ACTIVE, CredentialState.DEGRADED,
            CredentialState.PENDING);

    public record Result(Offboarding offboarding, OffboardingReport report) {
    }

    private final OrganizationService organizations;
    private final DependencyService dependencies;
    private final CredentialRepository credentialRows;
    private final CredentialService credentials;
    private final CredentialSpecService specs;
    private final ExchangeTokenRepository tokenRows;
    private final ExchangeTokenService tokens;
    private final OffboardingRepository offboardings;
    private final AuditService audit;
    private final Notifications notifications;
    private final ObjectMapper json;
    private final Clock clock;

    public OffboardingService(OrganizationService organizations, DependencyService dependencies,
                              CredentialRepository credentialRows, CredentialService credentials,
                              CredentialSpecService specs, ExchangeTokenRepository tokenRows,
                              ExchangeTokenService tokens, OffboardingRepository offboardings, AuditService audit,
                              Notifications notifications, ObjectMapper json, Clock clock) {
        this.organizations = organizations;
        this.dependencies = dependencies;
        this.credentialRows = credentialRows;
        this.credentials = credentials;
        this.specs = specs;
        this.tokenRows = tokenRows;
        this.tokens = tokens;
        this.offboardings = offboardings;
        this.audit = audit;
        this.notifications = notifications;
        this.json = json;
        this.clock = clock;
    }

    /** Offboards {@code userId}. Admins only, and not themselves. */
    public Result offboard(Principal admin, UUID userId) {
        admin.requireAdmin();
        if (admin.user().id().equals(userId)) {
            throw CredrosterException.invalid("You cannot offboard yourself. Ask another admin to do it.");
        }
        UUID orgId = admin.org().id();
        OrganizationUser user = organizations.user(orgId, userId);

        // 1. What depends on them, before anything changes.
        DependencyService.PersonImpact impact = dependencies.impact(admin, userId);
        List<OffboardingReport.Affected> affected = new ArrayList<>();
        for (DependencyService.SpecUsage usage : impact.specs()) {
            Set<String> applications = new LinkedHashSet<>();
            usage.dependents().stream().filter(DependencyService.Dependent::active)
                    .forEach(d -> applications.add(d.application()));
            applications.forEach(app -> affected.add(new OffboardingReport.Affected(app, usage.spec().name(),
                    usage.spec().key())));
        }

        // 2. Access ends: sign-in and exchange tokens stop working for a deactivated person.
        if (user.isActive()) {
            organizations.setStatus(admin, userId, UserStatus.DEACTIVATED);
        }

        // 3. Exchange tokens.
        List<OffboardingReport.TokenOutcome> tokenOutcomes = new ArrayList<>();
        for (ExchangeToken token : tokenRows.findByOrganizationIdAndUserIdOrderByCreatedAtDesc(orgId, userId)) {
            if (token.status() == TokenStatus.REVOKED) {
                continue;
            }
            boolean revoked;
            try {
                tokens.revoke(admin, token.id());
                revoked = true;
            } catch (RuntimeException e) {
                LOG.warn("offboarding {}: could not revoke token {}: {}", userId, token.id(), e.getMessage());
                revoked = false;
            }
            tokenOutcomes.add(new OffboardingReport.TokenOutcome(token.id().toString(), token.application(),
                    revoked));
        }

        // 4. Credentials, at the source too where it can be.
        Map<UUID, CredentialSpec> specsById = specs.list(orgId).stream()
                .collect(Collectors.toMap(CredentialSpec::id, Function.identity()));
        List<OffboardingReport.CredentialOutcome> credentialOutcomes = new ArrayList<>();
        for (Credential credential : credentialRows.findByOrganizationIdAndUserIdOrderByCreatedAtDesc(orgId, userId)) {
            if (!LIVE.contains(credential.state())) {
                continue;
            }
            CredentialSpec spec = specsById.get(credential.specId());
            String specName = spec == null ? "(deleted spec)" : spec.name();
            String source = spec == null ? "" : spec.source();
            String result;
            String note = null;
            try {
                Credential revoked = credentials.revoke(admin, credential.id());
                result = revoked.sourceRevocation() == null ? "UNSUPPORTED" : revoked.sourceRevocation();
            } catch (RuntimeException e) {
                LOG.warn("offboarding {}: could not revoke credential {}: {}", userId, credential.id(),
                        e.getMessage());
                result = "ERROR";
                note = e.getMessage();
            }
            credentialOutcomes.add(new OffboardingReport.CredentialOutcome(credential.id().toString(), specName,
                    source, credential.sourceAccount(), result, note));
        }

        // 5. The report.
        OffboardingReport report = new OffboardingReport(user.name(), user.email(), admin.user().name(),
                credentialOutcomes, tokenOutcomes, affected);
        Offboarding saved = offboardings.save(new Offboarding(UUID.randomUUID(), orgId, userId, admin.user().id(),
                clock.instant(), write(report)));
        audit.record(AuditEvent.of(orgId, AuditAction.USER_OFFBOARDED).actor(admin.user().id()).subject(userId)
                .target("offboarding", saved.id()).with("credentials", credentialOutcomes.size())
                .with("tokens", tokenOutcomes.size()).with("applications", affected.size())
                .with("manualRevocations", report.needsManualRevocation().size())
                .detail(credentialOutcomes.size() + " credentials, " + tokenOutcomes.size() + " tokens, "
                        + affected.size() + " application dependencies, "
                        + report.needsManualRevocation().size() + " to revoke at the source by hand"));
        notifications.offboardingFinished(orgId, saved.id(), report);
        return new Result(saved, report);
    }

    /** Whether an offboarding was ever recorded for the person: a deactivated person without one still needs it. */
    public boolean hasOffboarding(Principal admin, UUID userId) {
        admin.requireAdmin();
        return !offboardings.findByOrganizationIdAndUserIdOrderByStartedAtDesc(admin.org().id(), userId).isEmpty();
    }

    public List<Result> list(Principal admin, @Nullable UUID userId) {
        admin.requireAdmin();
        List<Offboarding> rows = userId == null
                ? offboardings.findByOrganizationIdOrderByStartedAtDesc(admin.org().id())
                : offboardings.findByOrganizationIdAndUserIdOrderByStartedAtDesc(admin.org().id(), userId);
        return rows.stream().map(o -> new Result(o, read(o.report()))).toList();
    }

    public Result get(Principal admin, UUID id) {
        admin.requireAdmin();
        Offboarding o = offboardings.findByIdAndOrganizationId(id, admin.org().id())
                .orElseThrow(() -> CredrosterException.notFound("offboarding"));
        return new Result(o, read(o.report()));
    }

    private String write(OffboardingReport report) {
        try {
            return json.writeValueAsString(report);
        } catch (IOException e) {
            throw new IllegalStateException("could not write the offboarding report", e);
        }
    }

    private OffboardingReport read(String report) {
        try {
            return json.readValue(report, OffboardingReport.class);
        } catch (IOException e) {
            throw new IllegalStateException("could not read an offboarding report", e);
        }
    }
}
