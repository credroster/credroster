package dev.credroster.review;

import dev.credroster.audit.AuditAction;
import dev.credroster.audit.AuditEvent;
import dev.credroster.audit.AuditService;
import dev.credroster.common.CredrosterException;
import dev.credroster.credential.Credential;
import dev.credroster.credential.CredentialRepository;
import dev.credroster.credential.CredentialService;
import dev.credroster.credential.CredentialState;
import dev.credroster.exchange.DependencyService;
import dev.credroster.job.JobQueue;
import dev.credroster.notification.AdminNotice;
import dev.credroster.notification.AdminNoticeRepository;
import dev.credroster.notification.NotificationEvent;
import dev.credroster.notification.Notifications;
import dev.credroster.org.Organization;
import dev.credroster.org.OrganizationService;
import dev.credroster.org.OrganizationUser;
import dev.credroster.org.OrganizationUserRepository;
import dev.credroster.org.Principal;
import dev.credroster.org.UserType;
import dev.credroster.spec.CredentialSpec;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.serde.ObjectMapper;
import io.micronaut.transaction.TransactionOperations;
import jakarta.inject.Singleton;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.sql.Connection;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Access reviews (roadmap C2). An admin starts a review over all credentials or one source's; each owner confirms or
 * revokes theirs (admins answer for identities, and may answer for a person, with a note); at the deadline unanswered
 * items are revoked or flagged. What each owner was shown and answered is kept as evidence and never changed.
 *
 * <p>An item is about access, an owner and a spec, not one value: the owner's current credential for the spec is the
 * one acted on, whichever value that is when they answer.
 */
@Singleton
public class AccessReviewService {

    private static final Logger LOG = LoggerFactory.getLogger(AccessReviewService.class);

    public static final String CLOSE_JOB = "access-review.close";
    static final String SYSTEM_ACTOR = "Access review";
    static final Duration MIN_DEADLINE = Duration.ofDays(1);
    static final Duration MAX_DEADLINE = Duration.ofDays(90);
    /** Reads this close to the deadline make a revoked credential "still in use" in the summary. */
    static final Duration IN_USE = Duration.ofDays(1);

    public enum Decision { CONFIRM, REVOKE }

    public record StartInput(String name, AccessReview.Scope scope, @Nullable String source, Instant deadline,
                             AccessReview.DeadlineAction deadlineAction) {
    }

    /** How many credentials and owners a review would cover. */
    public record Preview(int credentials, int owners, int identityCredentials) {
    }

    /** A review with its items. */
    public record Detail(AccessReview review, List<AccessReviewItem> items) {
    }

    /** An item to answer, with the review it belongs to. */
    public record OpenItem(AccessReview review, AccessReviewItem item) {
    }

    /** A credential's owner, spec and current value, with the snapshot to keep. */
    private record Candidate(OrganizationUser owner, CredentialSpec spec, Credential current, ItemSnapshot snapshot) {
    }

    private final AccessReviewRepository reviews;
    private final AccessReviewItemRepository items;
    private final CredentialRepository credentialRows;
    private final CredentialService credentials;
    private final OrganizationService organizations;
    private final OrganizationUserRepository users;
    private final DependencyService dependencies;
    private final AuditService audit;
    private final Notifications notifications;
    private final AdminNoticeRepository notices;
    private final JobQueue jobs;
    private final TransactionOperations<Connection> tx;
    private final ObjectMapper json;
    private final Clock clock;

    public AccessReviewService(AccessReviewRepository reviews, AccessReviewItemRepository items,
                               CredentialRepository credentialRows, CredentialService credentials,
                               OrganizationService organizations,
                               OrganizationUserRepository users,
                               DependencyService dependencies, AuditService audit, Notifications notifications,
                               AdminNoticeRepository notices, JobQueue jobs, TransactionOperations<Connection> tx,
                               ObjectMapper json, Clock clock) {
        this.reviews = reviews;
        this.items = items;
        this.credentialRows = credentialRows;
        this.credentials = credentials;
        this.organizations = organizations;
        this.users = users;
        this.dependencies = dependencies;
        this.audit = audit;
        this.notifications = notifications;
        this.notices = notices;
        this.jobs = jobs;
        this.tx = tx;
        this.json = json;
        this.clock = clock;
    }

    // ---- starting ----

    public Preview preview(Principal admin, AccessReview.Scope scope, @Nullable String source) {
        admin.requireAdmin();
        List<Candidate> found = candidates(admin.org(), scope, blankToNull(source));
        return new Preview(found.size(), (int) found.stream().map(c -> c.owner().id()).distinct().count(),
                (int) found.stream().filter(c -> c.owner().isIdentity()).count());
    }

    public Detail start(Principal admin, StartInput in) {
        admin.requireAdmin();
        Organization org = admin.org();
        String name = blankToNull(in.name());
        if (name == null) {
            throw CredrosterException.invalid("The review needs a name.");
        }
        if (in.scope() == null || in.deadlineAction() == null || in.deadline() == null) {
            throw CredrosterException.invalid("Choose what the review covers, its deadline and what happens then.");
        }
        String source = in.scope() == AccessReview.Scope.SOURCE ? blankToNull(in.source()) : null;
        if (in.scope() == AccessReview.Scope.SOURCE && source == null) {
            throw CredrosterException.invalid("Choose the source the review covers.");
        }
        Instant now = clock.instant();
        if (in.deadline().isBefore(now.plus(MIN_DEADLINE))) {
            throw CredrosterException.invalid("The deadline must be at least a day away, so owners have time to answer.");
        }
        if (in.deadline().isAfter(now.plus(MAX_DEADLINE))) {
            throw CredrosterException.invalid("The deadline must be at most 90 days away.");
        }
        return tx.executeWrite(status -> {
            // Serialize starts per organization so two admins cannot open overlapping reviews at the same moment.
            users.lock("access-review-start|" + org.id());
            Optional<AccessReview> overlapping = reviews.findByOrganizationIdAndStatus(org.id(),
                    AccessReview.Status.OPEN).stream().filter(r -> r.overlaps(in.scope(), source)).findFirst();
            if (overlapping.isPresent()) {
                throw CredrosterException.conflict("The review " + overlapping.get().name() + " is still open and covers "
                        + "some of the same credentials. Close or cancel it first.");
            }
            List<Candidate> found = candidates(org, in.scope(), source);
            if (found.isEmpty()) {
                throw CredrosterException.invalid("No credentials match: nobody holds a "
                        + (source == null ? "" : source + " ") + "credential right now.");
            }
            AccessReview review = reviews.save(new AccessReview(UUID.randomUUID(), org.id(), name, in.scope(), source,
                    in.deadline(), in.deadlineAction(), AccessReview.Status.OPEN, admin.user().id(), now, null, null,
                    null));
            List<AccessReviewItem> saved = new ArrayList<>();
            for (Candidate c : found) {
                saved.add(items.save(new AccessReviewItem(UUID.randomUUID(), review.id(), org.id(), c.owner().id(),
                        c.spec().id(), c.current().id(), null, write(c.snapshot()), AccessReviewItem.Status.PENDING,
                        null, null, null, null)));
            }
            jobs.enqueue(CLOSE_JOB, review.id().toString(), review.deadline());
            audit.record(AuditEvent.of(org.id(), AuditAction.ACCESS_REVIEW_STARTED).actor(admin.user().id())
                    .target("access_review", review.id()).with("name", name).with("scope", review.scope())
                    .with("source", review.scopeSource()).with("deadline", review.deadline().toString())
                    .with("deadlineAction", review.deadlineAction()).with("items", saved.size())
                    .detail(name + ": " + describeScope(review) + ", deadline " + review.deadline()
                            + ", unanswered " + (review.deadlineAction() == AccessReview.DeadlineAction.REVOKE
                            ? "revoked" : "flagged") + ", " + saved.size() + " credentials"));
            Map<UUID, Integer> byPerson = new LinkedHashMap<>();
            found.stream().filter(c -> !c.owner().isIdentity())
                    .forEach(c -> byPerson.merge(c.owner().id(), 1, Integer::sum));
            notifications.accessReviewStarted(org.id(), review.id(), name, review.deadline(), byPerson, saved.size(),
                    (int) found.stream().filter(c -> c.owner().isIdentity()).count(), admin.user().name());
            return new Detail(review, saved);
        });
    }

    /**
     * The current credential of every active owner for each spec in scope, with what to show about it. Archived specs
     * count: their credentials are still live access. Deactivated people are left out: offboarding covers them.
     */
    private List<Candidate> candidates(Organization org, AccessReview.Scope scope, @Nullable String source) {
        List<Candidate> found = new ArrayList<>();
        List<OrganizationUser> owners = organizations.allUsers(org.id()).stream()
                .filter(u -> u.isActive() && (u.type() == UserType.PERSON || u.type() == UserType.IDENTITY))
                .sorted(Comparator.comparing(OrganizationUser::name, String.CASE_INSENSITIVE_ORDER)).toList();
        for (OrganizationUser owner : owners) {
            for (DependencyService.SpecUsage usage : dependencies.usage(org.id(), owner.id())) {
                Credential current = usage.current();
                if (current == null || (scope == AccessReview.Scope.SOURCE && !usage.spec().source().equals(source))) {
                    continue;
                }
                found.add(new Candidate(owner, usage.spec(), current, snapshot(owner, usage)));
            }
        }
        return found;
    }

    private static ItemSnapshot snapshot(OrganizationUser owner, DependencyService.SpecUsage usage) {
        Credential c = usage.current();
        Instant lastRead = usage.dependents().stream().map(DependencyService.Dependent::lastReadAt)
                .filter(java.util.Objects::nonNull).max(Comparator.naturalOrder()).orElse(null);
        long reads = usage.dependents().stream().mapToLong(DependencyService.Dependent::recentReads).sum();
        List<String> readers = usage.dependents().stream().filter(DependencyService.Dependent::active)
                .map(DependencyService.Dependent::application).distinct().toList();
        return new ItemSnapshot(owner.name(), owner.isIdentity(), usage.spec().name(), usage.spec().key(),
                List.copyOf(usage.spec().scopeSet()), usage.spec().source(), c.sourceAccount(), c.state().name(),
                c.stateReason(), c.verification() == null ? null : c.verification().name(), c.expiry(),
                c.createdAt(), lastRead, reads, readers);
    }

    // ---- reading ----

    public List<AccessReview> list(Principal admin) {
        admin.requireAdmin();
        return reviews.findByOrganizationIdOrderByStartedAtDesc(admin.org().id());
    }

    public Detail get(Principal admin, UUID id) {
        admin.requireAdmin();
        AccessReview review = review(admin.org(), id);
        return new Detail(review, items.findByReviewId(review.id()));
    }

    /** The signed-in person's unanswered items in open reviews, and the ones they confirmed (which they may revoke). */
    public List<OpenItem> mine(Principal principal) {
        List<AccessReviewItem> own = items.findByOwnerId(principal.user().id()).stream()
                .filter(i -> i.status().answerable()).toList();
        if (own.isEmpty()) {
            return List.of();
        }
        Map<UUID, AccessReview> byId = reviews.findByIdIn(own.stream().map(AccessReviewItem::reviewId)
                .collect(Collectors.toSet())).stream().filter(AccessReview::open)
                .collect(Collectors.toMap(AccessReview::id, Function.identity()));
        return own.stream().filter(i -> byId.containsKey(i.reviewId()))
                .map(i -> new OpenItem(byId.get(i.reviewId()), i))
                .sorted(Comparator.comparing((OpenItem o) -> o.review().deadline())
                        .thenComparing(o -> snapshotOf(o.item()).specName(), String.CASE_INSENSITIVE_ORDER))
                .toList();
    }

    public ItemSnapshot snapshotOf(AccessReviewItem item) {
        try {
            return json.readValue(item.snapshot(), ItemSnapshot.class);
        } catch (IOException e) {
            throw new IllegalStateException("unreadable snapshot on review item " + item.id(), e);
        }
    }

    public Optional<ReviewSummary> summaryOf(AccessReview review) {
        if (review.summary() == null) {
            return Optional.empty();
        }
        try {
            return Optional.of(json.readValue(review.summary(), ReviewSummary.class));
        } catch (IOException e) {
            throw new IllegalStateException("unreadable summary on review " + review.id(), e);
        }
    }

    /**
     * For each of these credentials whose owner and spec the latest closed review covering them flagged, that review's
     * name: shown on the credential until a later review settles it or the value is replaced.
     */
    public Map<UUID, String> flagged(UUID organizationId, UUID ownerId, List<Credential> held) {
        List<AccessReviewItem> owned = items.findByOwnerId(ownerId);
        if (owned.isEmpty() || held.isEmpty()) {
            return Map.of();
        }
        Map<UUID, AccessReview> closed = reviews.findByIdIn(owned.stream().map(AccessReviewItem::reviewId)
                .collect(Collectors.toSet())).stream()
                .filter(r -> r.organizationId().equals(organizationId) && r.status() == AccessReview.Status.CLOSED)
                .collect(Collectors.toMap(AccessReview::id, Function.identity()));
        // The latest closed review's item per spec.
        Map<UUID, AccessReviewItem> latest = new HashMap<>();
        for (AccessReviewItem item : owned) {
            AccessReview review = closed.get(item.reviewId());
            if (review == null) {
                continue;
            }
            latest.merge(item.specId(), item, (a, b) -> closed.get(a.reviewId()).closedAt()
                    .isAfter(closed.get(b.reviewId()).closedAt()) ? a : b);
        }
        Map<UUID, String> flagged = new HashMap<>();
        for (AccessReviewItem item : latest.values()) {
            if (item.status() == AccessReviewItem.Status.FLAGGED && item.decidedCredentialId() != null) {
                held.stream().filter(c -> c.id().equals(item.decidedCredentialId())).findFirst()
                        .ifPresent(c -> flagged.put(c.id(), closed.get(item.reviewId()).name()));
            }
        }
        return flagged;
    }

    // ---- answering ----

    /**
     * Answers an item. The owner answers for a person's item; any admin for an identity's; an admin may answer for a
     * person too, with a note saying why. Confirming can later become revoking, not the other way round.
     */
    public AccessReviewItem decide(Principal principal, UUID itemId, Decision decision, @Nullable String note) {
        AccessReviewItem found = items.findByIdAndOrganizationId(itemId, principal.org().id())
                .orElseThrow(() -> CredrosterException.notFound("review item"));
        OrganizationUser owner = organizations.user(principal.org().id(), found.ownerId());
        boolean own = owner.id().equals(principal.user().id());
        if (!own && !principal.admin()) {
            throw CredrosterException.notFound("review item");
        }
        String reason = blankToNull(note);
        if (!own && !owner.isIdentity() && reason == null) {
            throw CredrosterException.invalid("Say why you are answering for " + owner.name() + ".");
        }
        if (decision == null) {
            throw CredrosterException.invalid("Confirm or revoke.");
        }
        return tx.executeWrite(status -> {
            AccessReviewItem item = items.findByIdForUpdate(itemId).orElseThrow();
            AccessReview review = reviews.findById(item.reviewId()).orElseThrow();
            if (!review.open()) {
                throw CredrosterException.conflict("The review " + review.name() + " is no longer open.");
            }
            if (!item.status().answerable()
                    || (item.status() == AccessReviewItem.Status.CONFIRMED && decision == Decision.CONFIRM)) {
                throw CredrosterException.conflict("This item was already answered.");
            }
            Instant now = clock.instant();
            Optional<Credential> current = current(item);
            if (current.isEmpty()) {
                return items.update(item.decided(AccessReviewItem.Status.GONE, null, null, now, null,
                        goneReason(owner)));
            }
            AccessReviewItem decided;
            if (decision == Decision.CONFIRM) {
                decided = items.update(item.decided(AccessReviewItem.Status.CONFIRMED, current.get().id(),
                        principal.user().id(), now, reason, null));
            } else {
                Credential revoked = credentials.revoke(principal, current.get().id());
                decided = items.update(item.decided(AccessReviewItem.Status.REVOKED, current.get().id(),
                        principal.user().id(), now, reason, sourceOutcome(revoked)));
            }
            audit.record(AuditEvent.of(principal.org().id(), AuditAction.ACCESS_REVIEW_DECIDED)
                    .actor(principal.user().id()).subject(owner.id()).target("access_review_item", item.id())
                    .with("review", review.name()).with("spec", snapshotOf(item).specKey())
                    .with("decision", decided.status()).with("onBehalf", !own).with("note", reason)
                    .detail(review.name() + ": " + snapshotOf(item).specName() + " " + decided.status()
                            + (own ? "" : " (on the owner's behalf)") + (reason == null ? "" : "; note: " + reason)));
            return decided;
        });
    }

    // ---- closing and cancelling ----

    /** Closes a review now instead of at its deadline. Items that cannot be revoked are marked as errors at once. */
    public Detail closeNow(Principal admin, UUID id) {
        admin.requireAdmin();
        AccessReview review = review(admin.org(), id);
        if (!review.open()) {
            throw CredrosterException.conflict("The review is no longer open.");
        }
        close(review.id(), admin.user().id(), true);
        return get(admin, id);
    }

    /**
     * Settles every unanswered item as the deadline action says and closes the review. Each item is settled in its own
     * transaction, so one source failing does not undo the others. Returns how many items could not be settled; unless
     * {@code finalAttempt}, those stay pending (with the error) and the review stays open, for the job to try again.
     */
    int close(UUID reviewId, @Nullable UUID closedBy, boolean finalAttempt) {
        AccessReview review = reviews.findById(reviewId).orElse(null);
        if (review == null || !review.open()) {
            return 0;
        }
        Organization org = organizations.get(review.organizationId());
        Principal system = new Principal(org, organizations.systemActor(org.id(), SYSTEM_ACTOR), true);
        Map<UUID, List<DependencyService.SpecUsage>> usageByOwner = new HashMap<>();
        List<ReviewSummary.RevokedInUse> inUse = new ArrayList<>();
        int failures = 0;
        for (AccessReviewItem pending : items.findByReviewIdAndStatus(reviewId, AccessReviewItem.Status.PENDING)) {
            try {
                settle(review, pending, system, usageByOwner, inUse, finalAttempt);
            } catch (RuntimeException e) {
                LOG.warn("access review {}: could not settle item {}: {}", reviewId, pending.id(), e.getMessage());
                String error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                tx.executeWrite(status -> items.findByIdForUpdate(pending.id())
                        .filter(i -> i.status() == AccessReviewItem.Status.PENDING)
                        .map(i -> items.update(finalAttempt
                                ? i.decided(AccessReviewItem.Status.ERROR, i.decidedCredentialId(), null,
                                clock.instant(), null, error)
                                : i.failedAttempt(error)))
                        .orElse(null));
                failures++;
            }
        }
        if (failures > 0 && !finalAttempt) {
            return failures;
        }
        finish(review, closedBy, inUse);
        return failures;
    }

    private void settle(AccessReview review, AccessReviewItem pending, Principal system,
                        Map<UUID, List<DependencyService.SpecUsage>> usageByOwner,
                        List<ReviewSummary.RevokedInUse> inUse, boolean finalAttempt) {
        tx.executeWrite(status -> {
            AccessReviewItem item = items.findByIdForUpdate(pending.id()).orElseThrow();
            if (item.status() != AccessReviewItem.Status.PENDING) {
                return null;
            }
            Instant now = clock.instant();
            Optional<Credential> current = current(item);
            if (current.isEmpty()) {
                OrganizationUser owner = organizations.user(item.organizationId(), item.ownerId());
                items.update(item.decided(AccessReviewItem.Status.GONE, null, null, now, null, goneReason(owner)));
                return null;
            }
            if (review.deadlineAction() == AccessReview.DeadlineAction.FLAG) {
                items.update(item.decided(AccessReviewItem.Status.FLAGGED, current.get().id(), null, now, null,
                        null));
                return null;
            }
            // Who was still reading it, before it is revoked.
            List<String> readers = usageByOwner.computeIfAbsent(item.ownerId(),
                            id -> dependencies.usage(item.organizationId(), id)).stream()
                    .filter(u -> u.spec().id().equals(item.specId())).findFirst()
                    .map(u -> u.dependents().stream().filter(d -> d.lastReadAt() != null
                                    && d.lastReadAt().isAfter(now.minus(IN_USE)))
                            .map(DependencyService.Dependent::application).distinct().toList())
                    .orElse(List.of());
            Credential revoked = credentials.revoke(system, current.get().id());
            items.update(item.decided(AccessReviewItem.Status.AUTO_REVOKED, current.get().id(), null, now, null,
                    sourceOutcome(revoked)));
            if (!readers.isEmpty()) {
                ItemSnapshot snapshot = snapshotOf(item);
                inUse.add(new ReviewSummary.RevokedInUse(snapshot.ownerName(), snapshot.specName(), readers));
            }
            return null;
        });
    }

    private void finish(AccessReview review, @Nullable UUID closedBy, List<ReviewSummary.RevokedInUse> inUse) {
        tx.executeWrite(status -> {
            List<AccessReviewItem> all = items.findByReviewId(review.id());
            Map<String, Long> counts = new TreeMap<>(all.stream()
                    .collect(Collectors.groupingBy(i -> i.status().name(), Collectors.counting())));
            // Owners who answered none of their items themselves (or through an admin).
            Map<UUID, List<AccessReviewItem>> byOwner = all.stream()
                    .collect(Collectors.groupingBy(AccessReviewItem::ownerId));
            List<String> unanswered = byOwner.values().stream()
                    .filter(list -> list.stream().allMatch(i -> i.decidedBy() == null))
                    .filter(list -> list.stream().anyMatch(i -> i.status() == AccessReviewItem.Status.AUTO_REVOKED
                            || i.status() == AccessReviewItem.Status.FLAGGED
                            || i.status() == AccessReviewItem.Status.ERROR))
                    .map(list -> snapshotOf(list.getFirst()).ownerName()).sorted().toList();
            ReviewSummary summary = new ReviewSummary(counts, unanswered, List.copyOf(inUse));
            Instant now = clock.instant();
            reviews.update(review.ended(AccessReview.Status.CLOSED, closedBy, now, write(summary)));
            audit.record(AuditEvent.of(review.organizationId(), AuditAction.ACCESS_REVIEW_CLOSED).actor(closedBy)
                    .target("access_review", review.id()).with("name", review.name()).with("counts", counts)
                    .detail(review.name() + ": " + counts));
            resolveStartedNotice(review, now);
            notifications.accessReviewClosed(review.organizationId(), review.id(), review.name(),
                    closedLines(review, all, summary));
            return null;
        });
    }

    private List<String> closedLines(AccessReview review, List<AccessReviewItem> all, ReviewSummary summary) {
        List<String> lines = new ArrayList<>();
        lines.add("Credentials reviewed: " + all.size());
        summary.counts().forEach((status, count) -> lines.add("  " + label(status) + ": " + count));
        if (!summary.revokedWhileInUse().isEmpty()) {
            lines.add("Revoked at the deadline while applications were still reading them (replace these first):");
            summary.revokedWhileInUse().forEach(r -> lines.add("  - " + r.spec() + " of " + r.owner() + ", read by "
                    + String.join(", ", r.applications())));
        }
        List<AccessReviewItem> flagged = all.stream().filter(i -> i.status() == AccessReviewItem.Status.FLAGGED)
                .toList();
        if (!flagged.isEmpty()) {
            lines.add("Flagged (nobody answered):");
            flagged.forEach(i -> {
                ItemSnapshot s = snapshotOf(i);
                lines.add("  - " + s.specName() + " of " + s.ownerName());
            });
        }
        List<AccessReviewItem> errors = all.stream().filter(i -> i.status() == AccessReviewItem.Status.ERROR)
                .toList();
        if (!errors.isEmpty()) {
            lines.add("Could not be revoked (revoke these by hand):");
            errors.forEach(i -> {
                ItemSnapshot s = snapshotOf(i);
                lines.add("  - " + s.specName() + " of " + s.ownerName() + ": " + i.outcome());
            });
        }
        return lines;
    }

    private static String label(String status) {
        return switch (status) {
            case "CONFIRMED" -> "Confirmed";
            case "REVOKED" -> "Revoked by the owner or an admin";
            case "AUTO_REVOKED" -> "Revoked at the deadline";
            case "FLAGGED" -> "Flagged at the deadline";
            case "GONE" -> "Already gone";
            case "ERROR" -> "Could not be revoked";
            case "CANCELLED" -> "Cancelled";
            default -> status;
        };
    }

    /** Cancels an open review. Answers already given stand (revocations happened); the rest are cancelled. */
    public Detail cancel(Principal admin, UUID id) {
        admin.requireAdmin();
        return tx.executeWrite(status -> {
            AccessReview review = review(admin.org(), id);
            if (!review.open()) {
                throw CredrosterException.conflict("The review is no longer open.");
            }
            Instant now = clock.instant();
            for (AccessReviewItem pending : items.findByReviewIdAndStatus(id, AccessReviewItem.Status.PENDING)) {
                items.findByIdForUpdate(pending.id()).filter(i -> i.status() == AccessReviewItem.Status.PENDING)
                        .ifPresent(i -> items.update(i.decided(AccessReviewItem.Status.CANCELLED, null, null, now,
                                null, null)));
            }
            AccessReview cancelled = reviews.update(review.ended(AccessReview.Status.CANCELLED, admin.user().id(), now,
                    null));
            audit.record(AuditEvent.of(admin.org().id(), AuditAction.ACCESS_REVIEW_CANCELLED)
                    .actor(admin.user().id()).target("access_review", id).with("name", review.name())
                    .detail(review.name()));
            resolveStartedNotice(review, now);
            return new Detail(cancelled, items.findByReviewId(id));
        });
    }

    // ---- helpers ----

    private AccessReview review(Organization org, UUID id) {
        return reviews.findByIdAndOrganizationId(id, org.id())
                .orElseThrow(() -> CredrosterException.notFound("access review"));
    }

    /** The owner's current value for the item's spec: the newest active or degraded one. */
    private Optional<Credential> current(AccessReviewItem item) {
        return credentialRows.findByUserIdAndSpecId(item.ownerId(), item.specId()).stream()
                .filter(c -> c.state() == CredentialState.ACTIVE || c.state() == CredentialState.DEGRADED)
                .max(Comparator.comparing(Credential::createdAt));
    }

    private static String goneReason(OrganizationUser owner) {
        return owner.isActive() ? "no current credential: it was revoked, expired or replaced by a value that failed"
                : "the owner was offboarded";
    }

    /** What revoking at the source did, as recorded on the credential. */
    private static String sourceOutcome(Credential revoked) {
        return revoked.sourceRevocation() == null ? "UNSUPPORTED" : revoked.sourceRevocation();
    }

    private void resolveStartedNotice(AccessReview review, Instant now) {
        for (AdminNotice notice : notices.findByOrganizationIdAndEventAndTargetIdAndResolvedAtIsNull(
                review.organizationId(), NotificationEvent.ACCESS_REVIEW_STARTED, review.id().toString())) {
            notices.update(notice.resolved(now, null));
        }
    }

    static String describeScope(AccessReview review) {
        return review.scope() == AccessReview.Scope.ALL ? "all credentials" : review.scopeSource() + " credentials";
    }

    private String write(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (IOException e) {
            throw new IllegalStateException("could not write review JSON", e);
        }
    }

    private static String blankToNull(@Nullable String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    /** Owners of open items, for reminders: person id to unanswered count, per open review. */
    Map<UUID, Integer> unansweredByPerson(AccessReview review) {
        Map<UUID, Integer> counts = new LinkedHashMap<>();
        for (AccessReviewItem item : items.findByReviewIdAndStatus(review.id(), AccessReviewItem.Status.PENDING)) {
            if (!snapshotOf(item).ownerIdentity()) {
                counts.merge(item.ownerId(), 1, Integer::sum);
            }
        }
        return counts;
    }

    /** Ids of open reviews, across organizations. */
    List<AccessReview> openReviews() {
        return reviews.findByStatus(AccessReview.Status.OPEN);
    }
}
