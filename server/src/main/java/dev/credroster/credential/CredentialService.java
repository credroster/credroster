package dev.credroster.credential;

import dev.credroster.audit.AuditAction;
import dev.credroster.audit.AuditEvent;
import dev.credroster.audit.AuditService;
import dev.credroster.common.CredrosterException;
import dev.credroster.org.AccessService;
import dev.credroster.org.Organization;
import dev.credroster.org.OrganizationUser;
import dev.credroster.org.OrganizationUserRepository;
import dev.credroster.org.Principal;
import dev.credroster.source.CredentialSource;
import dev.credroster.source.SourceConfigService;
import dev.credroster.source.SourceRegistry;
import dev.credroster.source.RevokeResult;
import dev.credroster.secretstore.SecretStoreRegistry;
import dev.credroster.secretstore.SecretValue;
import dev.credroster.spec.CredentialSpec;
import dev.credroster.spec.CredentialSpecService;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.transaction.TransactionOperations;
import jakarta.inject.Singleton;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.Connection;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Singleton
public class CredentialService {

    private static final Logger LOG = LoggerFactory.getLogger(CredentialService.class);
    public static final String VALIDATE_JOB = "credential.validate";

    private final CredentialRepository credentials;
    private final FingerprintService fingerprints;
    private final CredentialSpecService specs;
    private final OrganizationUserRepository users;
    private final AccessService access;
    private final SecretStoreRegistry stores;
    private final SourceRegistry sources;
    private final SourceConfigService sourceConfig;
    private final CredentialChecks checks;
    private final AuditService audit;
    private final TransactionOperations<Connection> tx;
    private final Clock clock;
    private final DestinationPins pins;

    public CredentialService(CredentialRepository credentials, CredentialSpecService specs,
                             OrganizationUserRepository users, AccessService access, SecretStoreRegistry stores,
                             SourceRegistry sources, SourceConfigService sourceConfig, CredentialChecks checks,
                             AuditService audit, TransactionOperations<Connection> tx, Clock clock,
                             FingerprintService fingerprints, DestinationPins pins) {
        this.fingerprints = fingerprints;
        this.pins = pins;
        this.credentials = credentials;
        this.specs = specs;
        this.users = users;
        this.access = access;
        this.stores = stores;
        this.sources = sources;
        this.sourceConfig = sourceConfig;
        this.checks = checks;
        this.audit = audit;
        this.tx = tx;
        this.clock = clock;
    }

    /**
     * Stores the value and records a PENDING credential; a job validates it. The value is written first and removed
     * again if the database write fails, so a row never points at a missing value.
     */
    public Credential submit(Principal principal, @Nullable UUID subjectId, UUID specId, SecretValue value) {
        OrganizationUser subject = access.subject(principal, subjectId);
        if (!access.canManageValues(principal, subject)) {
            throw CredrosterException.forbidden("only the team's admins can add its credentials");
        }
        if (!subject.isActive()) {
            throw CredrosterException.forbidden(subject.isTeam() ? "the team is deactivated" : "user is deactivated");
        }
        if (value.reveal().isBlank()) {
            throw CredrosterException.invalid("credential value is required");
        }
        Organization org = principal.org();
        CredentialSpec spec = specs.getActive(org.id(), specId);
        sources.get(spec.source());

        UUID id = UUID.randomUUID();
        SecretValue cleaned = SecretValue.of(value.reveal().strip());
        String fingerprint = fingerprints.fingerprint(cleaned);
        String reference = stores.put(org, "credentials/" + id, cleaned);
        try {
            return tx.executeWrite(status -> {
                Credential credential = credentials.save(
                        Credential.pending(id, org.id(), subject.id(), spec.id(), reference, fingerprint,
                                pins.current(org.id(), spec.source()), clock.instant()));
                checks.checkNow(id);
                audit.record(AuditEvent.of(org.id(), AuditAction.CREDENTIAL_SUBMITTED).actor(principal.user().id())
                        .subject(subject.id()).target("credential", id).with("spec", spec.key())
                        .with("specName", spec.name()).detail(spec.name()));
                return credential;
            });
        } catch (RuntimeException e) {
            try {
                stores.delete(org, reference);
            } catch (RuntimeException cleanup) {
                LOG.error("could not remove value {} after a failed submit", reference);
            }
            throw e;
        }
    }

    public List<Credential> list(Principal principal, @Nullable UUID subjectId) {
        OrganizationUser subject = access.subject(principal, subjectId);
        return credentials.findByOrganizationIdAndUserIdOrderByCreatedAtDesc(principal.org().id(), subject.id());
    }

    public Credential get(Principal principal, UUID credentialId) {
        Credential credential = credentials.findByIdAndOrganizationId(credentialId, principal.org().id())
                .orElseThrow(() -> CredrosterException.notFound("credential"));
        OrganizationUser owner = owner(credential);
        if (!access.canReadValues(principal, owner) && !principal.admin()) {
            throw CredrosterException.notFound("credential");
        }
        return credential;
    }

    /**
     * Returns the value to the owner (for identities, any organization admin; for a team, its members and any
     * organization admin). Every read is audited.
     */
    public SecretValue reveal(Principal principal, UUID credentialId) {
        Credential credential = credentials.findByIdAndOrganizationId(credentialId, principal.org().id())
                .orElseThrow(() -> CredrosterException.notFound("credential"));
        OrganizationUser owner = owner(credential);
        if (!access.canReadValues(principal, owner)) {
            audit.record(AuditEvent.of(principal.org().id(), AuditAction.CREDENTIAL_READ_REFUSED)
                    .actor(principal.user().id()).subject(owner.id()).target("credential", credential.id())
                    .with("via", "reveal").with("reason", "only the owner may see the value")
                    .detail("reveal refused: only the owner may see the value"));
            throw CredrosterException.notFound("credential");
        }
        SecretValue value = readValue(principal.org(), credential);
        audit.record(AuditEvent.of(principal.org().id(), AuditAction.CREDENTIAL_REVEALED)
                .actor(principal.user().id()).subject(owner.id()).target("credential", credential.id()));
        return value;
    }

    /**
     * Revokes in Credroster: the credential stops being served and its value is deleted. If the source supports
     * revocation it is also revoked there (best effort); the outcome is recorded on the credential.
     * Owners, organization admins and, for a team's, its team admins may revoke.
     */
    public Credential revoke(Principal principal, UUID credentialId) {
        Credential credential = credentials.findByIdAndOrganizationId(credentialId, principal.org().id())
                .orElseThrow(() -> CredrosterException.notFound("credential"));
        OrganizationUser owner = owner(credential);
        if (!access.canRevoke(principal, owner)) {
            if (access.canReadValues(principal, owner)) {
                throw CredrosterException.forbidden("only the team's admins can revoke its credentials");
            }
            throw CredrosterException.notFound("credential");
        }
        if (credential.state() == CredentialState.REVOKED) {
            return credential;
        }
        CredentialSpec spec = specs.get(credential.organizationId(), credential.specId());
        String sourceOutcome = revokeAtSource(principal.org(), spec, credential);

        // Mark revoked first so the value stops being served even if deleting it fails below.
        Credential revoked = tx.executeWrite(status -> {
            Credential updated = credentials.update(credential.withState(CredentialState.REVOKED,
                    "revoked in Credroster", sourceOutcome, clock.instant()));
            audit.record(AuditEvent.of(principal.org().id(), AuditAction.CREDENTIAL_REVOKED)
                    .actor(principal.user().id()).subject(owner.id()).target("credential", credential.id())
                    .with("sourceRevocation", sourceOutcome).detail("source: " + sourceOutcome));
            return updated;
        });
        if (revoked.valueReference() != null) {
            try {
                stores.delete(principal.org(), revoked.valueReference());
                return credentials.update(revoked.withoutValue(CredentialState.REVOKED, "revoked in Credroster",
                        sourceOutcome, clock.instant()));
            } catch (RuntimeException e) {
                LOG.error("credential {} revoked but its value could not be deleted", credential.id());
            }
        }
        return revoked;
    }

    /**
     * The owner agrees to send the value to its source's current address: Credroster pins it there and checks it again.
     * Only who may manage the value can (its owner, or an admin for an identity's).
     */
    public Credential confirmDestination(Principal principal, UUID credentialId) {
        Credential credential = credentials.findByIdAndOrganizationId(credentialId, principal.org().id())
                .orElseThrow(() -> CredrosterException.notFound("credential"));
        OrganizationUser owner = owner(credential);
        if (!access.canManageValues(principal, owner)) {
            throw CredrosterException.notFound("credential");
        }
        if (credential.state().isTerminal() || credential.valueReference() == null) {
            throw CredrosterException.invalid("This value is no longer in Credroster.");
        }
        CredentialSpec spec = specs.get(credential.organizationId(), credential.specId());
        return tx.executeWrite(status -> {
            Credential pinned = pins.confirm(credential, spec);
            checks.checkNow(credential.id());
            audit.record(AuditEvent.of(principal.org().id(), AuditAction.CREDENTIAL_DESTINATION_CONFIRMED)
                    .actor(principal.user().id()).subject(owner.id()).target("credential", credential.id())
                    .with("source", spec.source()).with("hosts", String.join(", ", hosts(spec)))
                    .detail(spec.name()));
            return pinned;
        });
    }

    /**
     * Checks the credential with its source again now, instead of at its next scheduled check: after someone fixes its
     * scopes at the source, it becomes active again without a new value. The check runs in the background within
     * seconds and is audited as usual. Who may revoke may ask (the owner, any admin, a team's admins); the check reveals
     * no value.
     */
    public Credential recheck(Principal principal, UUID credentialId) {
        Credential credential = credentials.findByIdAndOrganizationId(credentialId, principal.org().id())
                .orElseThrow(() -> CredrosterException.notFound("credential"));
        OrganizationUser owner = owner(credential);
        if (!access.canRevoke(principal, owner)) {
            if (access.canReadValues(principal, owner)) {
                throw CredrosterException.forbidden("only the team's admins can check its credentials again");
            }
            throw CredrosterException.notFound("credential");
        }
        if (credential.state().isTerminal() || credential.valueReference() == null) {
            throw CredrosterException.invalid("This value is no longer in Credroster.");
        }
        CredentialSpec spec = specs.get(credential.organizationId(), credential.specId());
        if (destinationHeld(credential, spec)) {
            throw CredrosterException.conflict("Its source's address changed. Confirm the new address first; "
                    + "that checks it again.");
        }
        return tx.executeWrite(status -> {
            checks.checkNow(credential.id());
            audit.record(AuditEvent.of(principal.org().id(), AuditAction.CREDENTIAL_RECHECK_REQUESTED)
                    .actor(principal.user().id()).subject(owner.id()).target("credential", credential.id())
                    .with("spec", spec.key()).detail(spec.name()));
            return credential;
        });
    }

    /** Of these credentials, the ones being checked with their source now or about to be. */
    public java.util.Set<UUID> checking(java.util.Collection<UUID> credentialIds) {
        return checks.checking(credentialIds);
    }

    /** Whether the credential's value is held back because its source's address changed (see DestinationPins). */
    public boolean destinationHeld(Credential credential, CredentialSpec spec) {
        return credential.valueReference() != null && !credential.state().isTerminal() && pins.held(credential, spec);
    }

    /** The hosts a spec's source sends values to now; empty for a source's built-in address. */
    public List<String> hosts(CredentialSpec spec) {
        return List.copyOf(dev.credroster.source.SourceDestination.hosts(sourceConfig.get(spec.organizationId(),
                spec.source())));
    }

    /** The newest ACTIVE credential of a user (or team) for a spec, with its value. Used by the machine API. */
    public Optional<ServedCredential> serve(Organization org, UUID userId, UUID specId) {
        return credentials.findByUserIdAndSpecIdAndStateOrderByCreatedAtDesc(userId, specId, CredentialState.ACTIVE)
                .stream().filter(c -> c.organizationId().equals(org.id()) && c.valueReference() != null).findFirst()
                .map(c -> new ServedCredential(c, readValue(org, c)));
    }

    /** The specs a person, identity or team holds an active, stored value for (what a CLI session may read). */
    public java.util.Set<UUID> heldSpecIds(UUID organizationId, UUID userId) {
        return credentials.findByOrganizationIdAndUserIdOrderByCreatedAtDesc(organizationId, userId).stream()
                .filter(c -> c.state() == CredentialState.ACTIVE && c.valueReference() != null)
                .map(Credential::specId).collect(java.util.stream.Collectors.toCollection(java.util.LinkedHashSet::new));
    }

    public record ServedCredential(Credential credential, SecretValue value) {
    }

    private String revokeAtSource(Organization org, CredentialSpec spec, Credential credential) {
        CredentialSource source = sources.get(spec.source());
        dev.credroster.source.SourceSettings settings = sourceConfig.get(org.id(), spec.source());
        if (!source.canRevoke(settings) || credential.valueReference() == null) {
            return RevokeResult.Status.UNSUPPORTED.name();
        }
        if (pins.mayContact(credential, spec).isEmpty()) {
            // The source now points somewhere its owner never agreed to: do not send the value there to revoke it.
            return RevokeResult.Status.FAILED.name();
        }
        try {
            SecretValue value = readValue(org, credential);
            return source.revoke(value, settings).status().name();
        } catch (RuntimeException e) {
            return RevokeResult.Status.FAILED.name();
        }
    }

    private SecretValue readValue(Organization org, Credential credential) {
        if (credential.valueReference() == null) {
            throw CredrosterException.notFound("credential value");
        }
        return stores.get(org, credential.valueReference())
                .orElseThrow(() -> CredrosterException.notFound("credential value"));
    }

    private OrganizationUser owner(Credential credential) {
        return users.findById(credential.userId()).orElseThrow(() -> CredrosterException.notFound("user"));
    }
}
