package dev.credroster.credential;

import dev.credroster.audit.AuditAction;
import dev.credroster.audit.AuditEvent;
import dev.credroster.audit.AuditService;
import dev.credroster.notification.Notifications;
import dev.credroster.org.Organization;
import dev.credroster.org.OrganizationRepository;
import dev.credroster.source.CredentialSource;
import dev.credroster.source.Inspection;
import dev.credroster.source.SourceConfigService;
import dev.credroster.source.SourceRegistry;
import dev.credroster.source.Verdict;
import dev.credroster.source.VerdictEvaluator;
import dev.credroster.secretstore.SecretStoreRegistry;
import dev.credroster.secretstore.SecretValue;
import dev.credroster.spec.CredentialSpec;
import dev.credroster.spec.CredentialSpecRepository;
import io.micronaut.context.annotation.Value;
import io.micronaut.transaction.TransactionOperations;
import jakarta.inject.Singleton;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.Connection;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Validates a credential against its spec: inspect at the source, turn the facts into a verdict, then move the
 * credential's state. Used for the first validation (PENDING) and for periodic re-validation.
 */
@Singleton
public class CredentialValidator {

    private static final Logger LOG = LoggerFactory.getLogger(CredentialValidator.class);

    /** Recorded on a credential the source refused after it had been valid. */
    public static final String REVOKED_AT_PROVIDER = "REVOKED_AT_PROVIDER";

    /** Recorded on a value that a newer one replaced. */
    public static final String REPLACED = "REPLACED";
    static final String REPLACED_REASON = "replaced by a newer value";

    public enum Outcome {
        /** State is settled for now. */
        DONE,
        /** The source could not be asked; try again later. */
        RETRY
    }

    private final CredentialRepository credentials;
    private final FingerprintService fingerprints;
    private final TransactionOperations<Connection> tx;
    private final CredentialSpecRepository specs;
    private final OrganizationRepository organizations;
    private final SecretStoreRegistry stores;
    private final SourceRegistry sources;
    private final SourceConfigService sourceConfig;
    private final dev.credroster.job.JobQueue jobs;
    private final AuditService audit;
    private final Notifications notifications;
    private final Clock clock;
    private final Duration interval;
    private final DestinationPins pins;

    public CredentialValidator(CredentialRepository credentials, FingerprintService fingerprints,
                               TransactionOperations<Connection> tx,
                               CredentialSpecRepository specs,
                               OrganizationRepository organizations, SecretStoreRegistry stores,
                               SourceRegistry sources, SourceConfigService sourceConfig,
                               dev.credroster.job.JobQueue jobs, AuditService audit,
                               Notifications notifications, Clock clock,
                               @Value("${credroster.validation.interval:PT6H}") Duration interval,
                               DestinationPins pins) {
        this.pins = pins;
        this.credentials = credentials;
        this.fingerprints = fingerprints;
        this.tx = tx;
        this.specs = specs;
        this.organizations = organizations;
        this.stores = stores;
        this.sources = sources;
        this.sourceConfig = sourceConfig;
        this.jobs = jobs;
        this.audit = audit;
        this.notifications = notifications;
        this.clock = clock;
        this.interval = interval;
    }

    public Outcome validate(UUID credentialId) {
        Optional<Credential> found = credentials.findById(credentialId);
        if (found.isEmpty() || found.get().state().isTerminal() || found.get().valueReference() == null) {
            return Outcome.DONE;
        }
        Credential credential = found.get();
        Organization org = organizations.findById(credential.organizationId()).orElseThrow();
        CredentialSpec spec = specs.findById(credential.specId()).orElseThrow();
        Optional<SecretValue> value = stores.get(org, credential.valueReference());
        if (value.isEmpty()) {
            settle(credential, credential.validated(CredentialState.DEGRADED, "value is missing from the secret store",
                    credential.verification(), null, null, clock.instant()), "missing-value");
            return Outcome.DONE;
        }

        if (credential.valueFingerprint() == null) {
            // Values added before fingerprints existed get one on their next check.
            String fingerprint = fingerprints.fingerprint(value.get());
            if (fingerprint != null) {
                Credential fingerprinted = credential.withFingerprint(fingerprint);
                if (writeIfUnchanged(credential, fingerprinted)) {
                    credential = fingerprinted;
                }
            }
        }

        Optional<Credential> mayContact = pins.mayContact(credential, spec);
        if (mayContact.isEmpty()) {
            // The source now points somewhere this value's owner never agreed to: hold the value back until they
            // confirm. Applications still read it; its state stays as it was.
            if (!DestinationPins.HELD.equals(credential.stateReason())) {
                writeIfUnchanged(credential, credential.withState(credential.state(), DestinationPins.HELD,
                        credential.sourceRevocation(), clock.instant()));
            }
            return Outcome.DONE;
        }
        credential = mayContact.get();

        CredentialSource source = sources.get(spec.source());
        Inspection inspection = source.inspect(value.get(), sourceConfig.get(org.id(), spec.source()));
        Verdict verdict = VerdictEvaluator.evaluate(spec.scopeSet(), inspection);
        if (verdict == Verdict.UNKNOWN) {
            LOG.info("credential {} could not be validated: {}", credentialId, inspection.note());
            if (credential.state() == CredentialState.PENDING) {
                // Say why it is still pending; the state itself only changes on a real answer.
                String why = "not checked yet: " + inspection.note();
                if (!why.equals(credential.stateReason())) {
                    writeIfUnchanged(credential, credential.withState(CredentialState.PENDING, why,
                            credential.sourceRevocation(), clock.instant()));
                }
            }
            return Outcome.RETRY;
        }
        apply(org, spec, credential, inspection, verdict);
        return Outcome.DONE;
    }

    /** Whether the credential is still waiting for its first answer from the source. */
    public boolean stillPending(UUID credentialId) {
        return credentials.findById(credentialId).map(c -> c.state() == CredentialState.PENDING).orElse(false);
    }

    private void apply(Organization org, CredentialSpec spec, Credential credential, Inspection inspection,
                       Verdict verdict) {
        Instant now = clock.instant();
        boolean first = credential.state() == CredentialState.PENDING;
        String subject = inspection.sourceSubject().orElse(null);
        Instant expiry = inspection.expiresAt().orElse(null);

        Credential next;
        String reason = null;
        switch (verdict) {
            case DEAD -> {
                boolean expired = !first && credential.expiry() != null && credential.expiry().isBefore(now);
                if (first) {
                    next = rejected(credential, "the source rejected the credential", now);
                } else {
                    CredentialState dead = expired ? CredentialState.EXPIRED : CredentialState.REVOKED;
                    String why = expired ? "expired" : "rejected by the source";
                    next = credential.validated(dead, why, credential.verification(), null, null, now)
                            .withState(dead, why, expired ? null : REVOKED_AT_PROVIDER, now);
                }
            }
            case VIOLATION -> {
                reason = "granted scopes " + inspection.grantedScopes().orElse(Set.of()) + " differ from the spec "
                        + spec.scopeSet();
                next = first ? rejected(credential, reason, now)
                        : credential.validated(CredentialState.DEGRADED, reason, credential.verification(), subject,
                        expiry, now);
            }
            case UNVERIFIABLE -> {
                if (!spec.allowUnverified()) {
                    reason = "the source cannot verify this credential's scopes and the spec does not allow that"
                            + (inspection.note().isBlank() ? "" : ": " + inspection.note());
                    next = first ? rejected(credential, reason, now)
                            : credential.validated(CredentialState.DEGRADED, reason, credential.verification(),
                            subject, expiry, now);
                } else {
                    next = checkSubject(credential, inspection, now).orElseGet(() -> credential.validated(
                            CredentialState.ACTIVE, null, Verification.ATTESTED, subject, expiry, now));
                }
            }
            default -> next = checkSubject(credential, inspection, now).orElseGet(() -> credential.validated(
                    CredentialState.ACTIVE, null, Verification.VERIFIED, subject, expiry, now));
        }
        Optional<String> accountName = inspection.sourceAccountName();
        if (accountName.isPresent() && subject != null && subject.equals(next.sourceSubject())) {
            next = next.withSourceAccountName(accountName.get());
        }
        if (first && next.state() == CredentialState.ACTIVE) {
            Optional<Credential> clash = subjectClash(spec, next, subject);
            if (clash.isPresent()) {
                next = rejected(credential, "this credential belongs to a different " + spec.source()
                        + " account than your existing credentials", now);
            }
        }
        if (!settle(credential, next, verdict.name())) {
            return;
        }
        if (next.state() == CredentialState.REJECTED) {
            discardValue(org, next);
        }
        if (next.state() == CredentialState.ACTIVE || next.state() == CredentialState.DEGRADED) {
            jobs.enqueue(CredentialService.VALIDATE_JOB, credential.id().toString(), now.plus(interval));
        }
        if (next.state() == CredentialState.ACTIVE) {
            retireOlderValues(org, spec, next);
        }
        if (first && next.state() == CredentialState.ACTIVE && subject != null) {
            List<Credential> shared = sharedAccount(spec, next, subject);
            if (!shared.isEmpty()) {
                notifications.sharedSourceAccount(next, shared);
            }
        }
    }

    /** Other owners' live credentials for the same account at the same source. */
    private List<Credential> sharedAccount(CredentialSpec spec, Credential candidate, String subject) {
        return credentials.findByOrganizationIdAndSourceSubjectAndStateIn(candidate.organizationId(), subject,
                        List.of(CredentialState.ACTIVE, CredentialState.DEGRADED)).stream()
                .filter(c -> !c.userId().equals(candidate.userId()))
                .filter(c -> specs.findById(c.specId()).map(s -> s.source().equals(spec.source())).orElse(false))
                .toList();
    }

    /**
     * A person has one current value per spec: the newest one that passed its check. Every older value for the same
     * spec that is not already finished (active, degraded, or still pending) is revoked as replaced and its value
     * deleted. If an even newer value has already passed, the one that just passed is the one replaced.
     */
    private void retireOlderValues(Organization org, CredentialSpec spec, Credential passed) {
        List<Credential> values = credentials.findByUserIdAndSpecId(passed.userId(), passed.specId());
        Credential current = values.stream()
                .filter(c -> c.state() == CredentialState.ACTIVE || c.state() == CredentialState.DEGRADED)
                // Equal timestamps are possible; then the value that just passed counts as the newer one.
                .max(Comparator.comparing(Credential::createdAt)
                        .thenComparing(c -> c.id().equals(passed.id())))
                .orElse(passed);
        for (Credential older : values) {
            if (older.id().equals(current.id()) || older.state().isTerminal()
                    || older.createdAt().isAfter(current.createdAt())) {
                continue;
            }
            Instant now = clock.instant();
            Credential replaced = older.withState(CredentialState.REVOKED, REPLACED_REASON, REPLACED, now);
            if (!writeIfUnchanged(older, replaced)) {
                continue;
            }
            String reason = REPLACED_REASON;
            // The same secret submitted again is the value that stays: revoking it at the source would kill it.
            boolean sameSecret = older.valueFingerprint() != null
                    && older.valueFingerprint().equals(current.valueFingerprint());
            if (spec.revokeReplaced() && older.valueReference() != null && !sameSecret) {
                String outcome = revokeAtSource(org, spec, older);
                if (outcome != null) {
                    reason = REPLACED_REASON + "; " + outcome;
                    Credential noted = replaced.withState(CredentialState.REVOKED, reason, REPLACED, now);
                    if (writeIfUnchanged(replaced, noted)) {
                        replaced = noted;
                    }
                }
            }
            audit.record(AuditEvent.of(org.id(), AuditAction.CREDENTIAL_REPLACED).subject(older.userId())
                    .target("credential", older.id()).with("by", current.id().toString()).with("reason", reason)
                    .detail("by " + current.id() + (reason.equals(REPLACED_REASON) ? "" : "; " + reason)));
            if (older.valueReference() != null) {
                try {
                    stores.delete(org, older.valueReference());
                    writeIfUnchanged(replaced, replaced.withoutValue(CredentialState.REVOKED, reason,
                            REPLACED, now));
                } catch (RuntimeException e) {
                    LOG.error("credential {} was replaced but its value could not be deleted", older.id());
                }
            }
        }
    }

    /** A credential whose source account changed since it was first validated is degraded. */
    private Optional<Credential> checkSubject(Credential credential, Inspection inspection, Instant now) {
        String subject = inspection.sourceSubject().orElse(null);
        if (subject != null && credential.sourceSubject() != null && !subject.equals(credential.sourceSubject())) {
            String newAccount = Credential.accountLabel(subject, inspection.sourceAccountName().orElse(null));
            return Optional.of(credential.validated(CredentialState.DEGRADED,
                    "the source account changed from " + credential.sourceAccount() + " to " + newAccount,
                    credential.verification(), null, null, now));
        }
        return Optional.empty();
    }

    /**
     * Within one source, all of a user's credentials must belong to the same source account, so a person cannot
     * satisfy a spec with a colleague's or a shared token. Values of the same spec do not count: a new value replaces
     * them, so it may move that spec to another account.
     */
    private Optional<Credential> subjectClash(CredentialSpec spec, Credential candidate, String subject) {
        if (subject == null) {
            return Optional.empty();
        }
        return credentials.findByUserId(candidate.userId()).stream()
                .filter(c -> !c.id().equals(candidate.id()) && !c.specId().equals(candidate.specId()))
                .filter(c -> c.state() == CredentialState.ACTIVE || c.state() == CredentialState.DEGRADED)
                .filter(c -> c.sourceSubject() != null && !c.sourceSubject().equals(subject))
                .filter(c -> specs.findById(c.specId()).map(s -> s.source().equals(spec.source())).orElse(false))
                .findFirst();
    }

    private Credential rejected(Credential credential, String reason, Instant now) {
        return credential.withState(CredentialState.REJECTED, reason, null, now);
    }

    /**
     * Revokes a replaced value at the source, when the source can. Returns what to add to the reason, or null when
     * the source cannot revoke. The value is read before it is deleted from the secret store.
     */
    private String revokeAtSource(Organization org, CredentialSpec spec, Credential older) {
        String valueReference = older.valueReference();
        CredentialSource source = sources.get(spec.source());
        dev.credroster.source.SourceSettings settings = sourceConfig.get(org.id(), spec.source());
        if (!source.canRevoke(settings)) {
            return null;
        }
        if (pins.mayContact(older, spec).isEmpty()) {
            return "not revoked at the source: its address changed since this value was added; revoke it there yourself";
        }
        try {
            Optional<SecretValue> value = stores.get(org, valueReference);
            if (value.isEmpty()) {
                return "could not revoke it at the source: the value is missing";
            }
            dev.credroster.source.RevokeResult result = source.revoke(value.get(), settings);
            return switch (result.status()) {
                case REVOKED -> "revoked at the source";
                case REQUESTED -> "revocation requested at the source";
                case UNSUPPORTED -> null;
                case FAILED -> "revoking it at the source failed: " + result.message();
            };
        } catch (RuntimeException e) {
            LOG.warn("could not revoke a replaced value at {}: {}", spec.source(), e.getMessage());
            return "revoking it at the source failed";
        }
    }

    /**
     * Saves a check's outcome; see {@link #writeIfUnchanged}. The audit entry and the notification are written in the
     * same transaction, under the row lock: when two instances check the same credential at once only the one whose
     * write wins records and notifies, and a crash cannot keep the change but lose its notification.
     */
    private boolean settle(Credential before, Credential after, String verdict) {
        boolean written = writeIfUnchanged(before, after, () -> {
            audit.record(AuditEvent.of(after.organizationId(), AuditAction.CREDENTIAL_VALIDATED)
                    .subject(after.userId()).target("credential", after.id()).with("from", before.state())
                    .with("to", after.state()).with("verdict", verdict).with("reason", after.stateReason())
                    .detail(before.state() + " -> " + after.state() + " (" + verdict + ")"
                            + (after.stateReason() == null ? "" : ": " + after.stateReason())));
            notifications.credentialChecked(before, after);
        });
        if (!written) {
            LOG.info("credential {} changed while it was checked; the result was dropped", before.id());
        }
        return written;
    }

    /**
     * Writes {@code after} only if the row still has the state and value it had when {@code before} was read. A check
     * can take seconds; if the credential was revoked or replaced meanwhile, its result no longer applies and must not
     * bring it back. The row is locked while comparing, so two writers cannot both win.
     */
    private boolean writeIfUnchanged(Credential before, Credential after) {
        return writeIfUnchanged(before, after, () -> { });
    }

    /** As {@link #writeIfUnchanged(Credential, Credential)}, running {@code alsoInTransaction} after a winning write. */
    private boolean writeIfUnchanged(Credential before, Credential after, Runnable alsoInTransaction) {
        return tx.executeWrite(status -> {
            Credential locked = credentials.findByIdForUpdate(before.id()).orElse(null);
            if (locked == null || locked.state() != before.state()
                    || !Objects.equals(locked.valueReference(), before.valueReference())) {
                return false;
            }
            // The destination changes only through DestinationPins: keep the stored one, so a confirm made while this
            // check ran is not undone.
            credentials.update(after.withDestination(locked.destination()));
            alsoInTransaction.run();
            return true;
        });
    }

    private void discardValue(Organization org, Credential rejected) {
        try {
            stores.delete(org, rejected.valueReference());
            credentials.update(rejected.withoutValue(CredentialState.REJECTED, rejected.stateReason(), null,
                    clock.instant()));
        } catch (RuntimeException e) {
            LOG.error("rejected credential {} still has a value in the secret store", rejected.id());
        }
    }
}
