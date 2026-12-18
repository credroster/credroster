package dev.credroster.notification;

import dev.credroster.adminapi.AdminApiKey;
import dev.credroster.credential.Credential;
import dev.credroster.credential.CredentialState;
import dev.credroster.credential.CredentialValidator;
import dev.credroster.exchange.ExchangeToken;
import dev.credroster.leak.LeakService;
import dev.credroster.offboarding.OffboardingReport;
import dev.credroster.org.OrganizationService;
import dev.credroster.org.OrganizationUser;
import dev.credroster.spec.CredentialSpec;
import dev.credroster.spec.CredentialSpecRepository;
import io.micronaut.core.annotation.Nullable;
import jakarta.inject.Singleton;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Builds the notification for each thing Credroster notifies about and publishes it. Who hears about what:
 *
 * <ul>
 *   <li>A person is emailed about their own credentials and exchange tokens.</li>
 *   <li>Admins (a notice in the app, and the email channels subscribed to the event) hear about what belongs to an
 *       identity, which has no one else to tell; about degraded credentials and credentials revoked at the source,
 *       which may mean a policy problem or an incident whoever owns them; and about admin API keys, offboarding and
 *       leaks.</li>
 * </ul>
 *
 * Nothing here includes a credential value, a fingerprint or a token.
 */
@Singleton
public class Notifications {

    static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMMM yyyy").withZone(ZoneOffset.UTC);

    private final Notifier notifier;
    private final CredentialSpecRepository specs;
    private final OrganizationService organizations;
    private final AdminNoticeRepository notices;

    public Notifications(Notifier notifier, CredentialSpecRepository specs, OrganizationService organizations,
                         AdminNoticeRepository notices) {
        this.notifier = notifier;
        this.specs = specs;
        this.organizations = organizations;
        this.notices = notices;
    }

    // ---- credentials ----

    /** The event a check's state change is, if it is one people hear about. */
    public static Optional<NotificationEvent> eventFor(Credential before, Credential after) {
        if (before.state() == after.state()) {
            return Optional.empty();
        }
        return Optional.ofNullable(switch (after.state()) {
            case REJECTED -> before.state() == CredentialState.PENDING ? NotificationEvent.CREDENTIAL_REJECTED : null;
            case DEGRADED -> before.state() == CredentialState.ACTIVE ? NotificationEvent.CREDENTIAL_DEGRADED : null;
            case EXPIRED -> NotificationEvent.CREDENTIAL_EXPIRED;
            case REVOKED -> CredentialValidator.REVOKED_AT_PROVIDER.equals(after.sourceRevocation())
                    ? NotificationEvent.CREDENTIAL_REVOKED_AT_SOURCE : null;
            default -> null;
        });
    }

    /** Publishes what a check that moved {@code before} to {@code after} means, if anything. */
    public void credentialChecked(Credential before, Credential after) {
        eventFor(before, after).ifPresent(event -> {
            CredentialSpec spec = specs.findById(after.specId()).orElse(null);
            OrganizationUser owner = organizations.user(after.organizationId(), after.userId());
            String what = specName(spec);
            String title = switch (event) {
                case CREDENTIAL_REJECTED -> what + " was not accepted";
                case CREDENTIAL_DEGRADED -> what + " is degraded";
                case CREDENTIAL_EXPIRED -> what + " has expired";
                case CREDENTIAL_REVOKED_AT_SOURCE -> what + " was revoked at " + source(spec);
                default -> what;
            };
            List<String> lines = credentialLines(spec, after, owner);
            if (after.stateReason() != null) {
                lines.add("Why: " + after.stateReason());
            }
            lines.add(switch (event) {
                case CREDENTIAL_REJECTED -> "The value was discarded. Create one that matches the spec and add it again.";
                case CREDENTIAL_EXPIRED, CREDENTIAL_REVOKED_AT_SOURCE ->
                        "Applications reading it get no value until a new one is added.";
                default -> "It is still served. Replace it with one that matches the spec.";
            });
            boolean everyone = event == NotificationEvent.CREDENTIAL_DEGRADED
                    || event == NotificationEvent.CREDENTIAL_REVOKED_AT_SOURCE;
            publishFor(owner, event, everyone, title, lines, credentialLink(owner), "credential", after.id());
        });
    }

    /**
     * A credential that just passed belongs to the same source account as other owners' credentials: a shared or
     * borrowed token. It is accepted (Credroster has no shared secrets yet), but admins are told once per account while
     * the notice is open.
     */
    public void sharedSourceAccount(Credential added, List<Credential> others) {
        CredentialSpec spec = specs.findById(added.specId()).orElse(null);
        String account = source(spec) + ":" + added.sourceSubject();
        if (!notices.findByOrganizationIdAndEventAndTargetIdAndResolvedAtIsNull(added.organizationId(),
                NotificationEvent.SHARED_SOURCE_ACCOUNT, account).isEmpty()) {
            return;
        }
        Set<UUID> owners = new LinkedHashSet<>();
        owners.add(added.userId());
        others.forEach(c -> owners.add(c.userId()));
        List<String> lines = new ArrayList<>();
        lines.add("Source: " + source(spec) + ", account " + added.sourceAccount());
        lines.add("Held by: " + String.join(", ", owners.stream()
                .map(id -> organizations.user(added.organizationId(), id))
                .map(o -> o.name() + label(o)).toList()));
        lines.add("Each owner's credentials are checked separately, so one person can register a token from someone "
                + "else's account. If the account is not meant to be shared, revoke the extra credentials and ask "
                + "for each person's own token.");
        notifier.publish(new Notification(added.organizationId(), NotificationEvent.SHARED_SOURCE_ACCOUNT, Set.of(),
                true, owners.size() + " owners hold credentials for one " + source(spec) + " account", lines,
                "/admin/users", "source_account", account));
    }

    /** A credential expires within {@code threshold} ("14 days", "3 days"). */
    public void credentialExpiring(Credential credential, String threshold) {
        CredentialSpec spec = specs.findById(credential.specId()).orElse(null);
        OrganizationUser owner = organizations.user(credential.organizationId(), credential.userId());
        List<String> lines = credentialLines(spec, credential, owner);
        lines.add("Add a new value before then; applications pick it up on their next read.");
        publishFor(owner, NotificationEvent.CREDENTIAL_EXPIRING, false,
                specName(spec) + " expires within " + threshold, lines, credentialLink(owner), "credential",
                credential.id());
    }

    // ---- exchange tokens and admin API keys ----

    public void exchangeTokenExpiring(ExchangeToken token, String threshold) {
        OrganizationUser owner = organizations.user(token.organizationId(), token.userId());
        List<String> lines = new ArrayList<>();
        lines.add("Application: " + token.application());
        lines.add("Belongs to: " + owner.name());
        lines.add("Expires: " + DAY.format(token.expiry()));
        lines.add("Create a new token and give it to the application before then.");
        String link = owner.isIdentity() ? "/admin/identities/" + owner.id() : owner.isTeam() ? credentialLink(owner)
                : "/tokens";
        publishFor(owner, NotificationEvent.EXCHANGE_TOKEN_EXPIRING, false,
                "The exchange token for " + token.application() + " expires within " + threshold, lines, link,
                "exchange_token", token.id());
    }

    public void adminApiKeyExpiring(AdminApiKey key, String threshold) {
        List<String> lines = List.of("Key: " + key.name(), "Expires: " + DAY.format(key.expiresAt()),
                "Create a new key and update the automation that uses it (Terraform, CI) before then.");
        notifier.publish(new Notification(key.organizationId(), NotificationEvent.ADMIN_API_KEY_EXPIRING, Set.of(),
                true, "The admin API key " + key.name() + " expires within " + threshold, lines,
                "/admin/settings/api-keys", "admin_api_key", key.id().toString()));
    }

    // ---- offboarding and leaks ----

    public void offboardingFinished(UUID organizationId, UUID offboardingId, OffboardingReport report) {
        List<String> lines = new ArrayList<>();
        lines.add("Person: " + report.userName() + (report.email() == null ? "" : " <" + report.email() + ">"));
        lines.add("Started by: " + (report.startedByName() == null ? "unknown" : report.startedByName()));
        lines.add("Credentials revoked: " + report.credentials().size() + ", exchange tokens revoked: "
                + report.tokens().stream().filter(OffboardingReport.TokenOutcome::revoked).count());
        List<OffboardingReport.CredentialOutcome> manual = report.needsManualRevocation();
        if (!manual.isEmpty()) {
            lines.add("Revoke these at the source by hand:");
            manual.forEach(c -> lines.add("  - " + c.specName() + " (" + c.source() + ")"
                    + (c.sourceSubject() == null ? "" : ", account " + c.sourceSubject())
                    + ": " + c.result() + (c.note() == null ? "" : ", " + c.note())));
        }
        if (!report.affected().isEmpty()) {
            lines.add("Applications that read their credentials and need a new owner for them:");
            report.affected().forEach(a -> lines.add("  - " + a.application() + " (" + a.specName() + ")"));
        }
        notifier.publish(new Notification(organizationId, NotificationEvent.OFFBOARDING_FINISHED, Set.of(), true,
                report.userName() + " was offboarded", lines, "/admin/users", "offboarding",
                offboardingId.toString()));
    }

    /** A leak lookup matched: the owners hear about theirs, admins about all of it. */
    public void leakReported(UUID organizationId, LeakService.Report report, String reportedBy) {
        Set<UUID> owners = new LinkedHashSet<>();
        List<String> lines = new ArrayList<>();
        lines.add("Reported by: " + reportedBy);
        for (LeakService.CredentialMatch match : report.credentials()) {
            if (match.owner().isPerson()) {
                owners.add(match.owner().id());
            }
            lines.add("Credential: " + specName(match.spec()) + ", owned by " + match.owner().name() + ", state "
                    + match.credential().state().name().toLowerCase(java.util.Locale.ROOT)
                    + (match.credential().sourceSubject() == null ? ""
                    : ", account " + match.credential().sourceAccount()));
        }
        if (report.token() != null) {
            if (report.token().owner().isPerson()) {
                owners.add(report.token().owner().id());
            }
            lines.add("Exchange token: " + report.token().token().application() + ", owned by "
                    + report.token().owner().name());
        }
        lines.add("Revoke it and add a replacement: the value is no longer secret.");
        notifier.publish(new Notification(organizationId, NotificationEvent.LEAK_REPORTED, owners, true,
                "A leaked value matched " + (report.credentials().isEmpty() ? "an exchange token" : "a credential"),
                lines, "/admin/leaks", null, null));
    }

    /**
     * A source's address changed, so its people's credentials are held back: each owner is asked to confirm the new
     * address for theirs, and the admins get a notice with the count.
     */
    public void sourceAddressChanged(UUID organizationId, String sourceName, List<String> hosts,
                                     java.util.Map<UUID, List<String>> specNamesByOwner) {
        String where = hosts.isEmpty() ? "its built-in address" : String.join(", ", hosts);
        specNamesByOwner.forEach((owner, names) -> notifier.publish(new Notification(organizationId,
                NotificationEvent.SOURCE_ADDRESS_CHANGED, Set.of(owner), false,
                "Confirm the new address for " + sourceName,
                List.of("Source: " + sourceName, "New address: " + where, "Your credentials: " + String.join(", ", names),
                        "Credroster does not send these to the new address until you confirm it on your Credentials "
                                + "page. Applications still read them. If you did not expect this change, ask your "
                                + "admins before confirming."),
                "/credentials", null, null)));
        int held = specNamesByOwner.values().stream().mapToInt(List::size).sum();
        notifier.publish(new Notification(organizationId, NotificationEvent.SOURCE_ADDRESS_CHANGED, Set.of(), true,
                sourceName + "'s address changed",
                List.of("New address: " + where, "Held until their owners confirm: " + held + " credential"
                        + (held == 1 ? "" : "s") + " of " + specNamesByOwner.size() + " "
                        + (specNamesByOwner.size() == 1 ? "person" : "people")),
                "/admin/sources", null, null));
    }

    // ---- access reviews ----

    /**
     * A review started: each person with items is asked by email to answer, and the admins get a notice (it stays open
     * until the review ends, since admins answer for identities) and an email to the channels.
     */
    public void accessReviewStarted(UUID organizationId, UUID reviewId, String name, Instant deadline,
                                    java.util.Map<UUID, Integer> itemsByPerson, int items, int identityItems,
                                    String startedBy) {
        itemsByPerson.forEach((personId, count) -> notifier.publish(new Notification(organizationId,
                NotificationEvent.ACCESS_REVIEW_STARTED, Set.of(personId), false,
                "Access review: please review " + count + (count == 1 ? " credential" : " credentials") + " by "
                        + DAY.format(deadline),
                List.of("Review: " + name, "Started by: " + startedBy, "Deadline: " + DAY.format(deadline),
                        "For each credential, confirm you still need it or revoke it. Your credentials page lists them."),
                "/", null, null)));
        List<String> lines = new ArrayList<>();
        lines.add("Review: " + name);
        lines.add("Started by: " + startedBy);
        lines.add("Credentials to review: " + items + ", of which " + identityItems + " belong to identities and are"
                + " answered by admins");
        lines.add("Deadline: " + DAY.format(deadline));
        notifier.publish(new Notification(organizationId, NotificationEvent.ACCESS_REVIEW_STARTED, Set.of(), true,
                "Access review " + name + " started", lines, "/admin/access-reviews/" + reviewId, "access_review",
                reviewId.toString()));
    }

    /** A person has not answered all of their items and the deadline is near. */
    public void accessReviewReminder(UUID organizationId, String name, Instant deadline, UUID personId, int unanswered,
                                     boolean revokeAtDeadline) {
        notifier.publish(new Notification(organizationId, NotificationEvent.ACCESS_REVIEW_REMINDER, Set.of(personId),
                false, "Access review: " + unanswered + (unanswered == 1 ? " credential" : " credentials")
                + " still to review by " + DAY.format(deadline),
                List.of("Review: " + name, "Deadline: " + DAY.format(deadline), revokeAtDeadline
                        ? "Credentials you have not answered for by then are revoked."
                        : "Credentials you have not answered for by then are flagged for the admins."),
                "/", null, null));
    }

    /** A review closed: the admins get a notice and the channels an email with the outcome. */
    public void accessReviewClosed(UUID organizationId, UUID reviewId, String name, List<String> lines) {
        notifier.publish(new Notification(organizationId, NotificationEvent.ACCESS_REVIEW_CLOSED, Set.of(), true,
                "Access review " + name + " closed", lines, "/admin/access-reviews/" + reviewId, "access_review",
                reviewId.toString()));
    }

    // ---- audit streams ----

    /** An audit stream has not delivered for a while: the SIEM is missing entries, and retention is held back. */
    public void auditStreamFailing(UUID organizationId, UUID streamId, String name, Instant since, String error) {
        notifier.publish(new Notification(organizationId, NotificationEvent.AUDIT_STREAM_FAILING, Set.of(), true,
                "The audit stream " + name + " is failing",
                List.of("Stream: " + name, "Failing since: " + DAY.format(since), "Last error: " + error,
                        "Entries are kept and sent once it works again; until then they are not deleted by retention."),
                "/admin/settings/audit", "audit_stream", streamId.toString()));
    }

    // ---- helpers ----

    /** Identities and teams have no one to tell but the admins; people are told themselves. */
    private void publishFor(OrganizationUser owner, NotificationEvent event, boolean alsoAdmins, String title,
                            List<String> lines, String link, String targetType, UUID targetId) {
        boolean person = owner.isPerson();
        notifier.publish(new Notification(owner.organizationId(), event, person ? Set.of(owner.id()) : Set.of(),
                !person || alsoAdmins, title, List.copyOf(lines), link, targetType, targetId.toString()));
    }

    private static String label(OrganizationUser owner) {
        return owner.isIdentity() ? " (identity)" : owner.isTeam() ? " (team)" : "";
    }

    private static List<String> credentialLines(@Nullable CredentialSpec spec, Credential credential,
                                                OrganizationUser owner) {
        List<String> lines = new ArrayList<>();
        lines.add("Spec: " + specName(spec) + (spec == null ? "" : " (" + spec.key() + ")"));
        lines.add("Source: " + source(spec) + (credential.sourceSubject() == null ? ""
                : ", account " + credential.sourceAccount()));
        lines.add("Belongs to: " + owner.name() + label(owner));
        Instant expiry = credential.expiry();
        if (expiry != null) {
            lines.add("Expires: " + DAY.format(expiry));
        }
        return lines;
    }

    private static String credentialLink(OrganizationUser owner) {
        return owner.isIdentity() ? "/admin/identities/" + owner.id() : owner.isTeam() ? "/teams/" + owner.id() : "/";
    }

    private static String specName(@Nullable CredentialSpec spec) {
        return spec == null ? "A credential" : spec.name();
    }

    private static String source(@Nullable CredentialSpec spec) {
        return spec == null ? "its source" : spec.source();
    }
}
