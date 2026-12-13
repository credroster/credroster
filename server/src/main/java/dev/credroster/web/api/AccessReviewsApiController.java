package dev.credroster.web.api;

import dev.credroster.common.CredrosterException;
import dev.credroster.org.OrganizationUser;
import dev.credroster.org.Principal;
import dev.credroster.review.AccessReview;
import dev.credroster.review.AccessReviewItem;
import dev.credroster.review.AccessReviewService;
import dev.credroster.review.ItemSnapshot;
import dev.credroster.review.ReviewSummary;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.MediaType;
import io.micronaut.http.annotation.Body;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Get;
import io.micronaut.http.annotation.PathVariable;
import io.micronaut.http.annotation.Post;
import io.micronaut.http.annotation.Produces;
import io.micronaut.http.annotation.QueryValue;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.micronaut.security.annotation.Secured;
import io.micronaut.security.authentication.Authentication;
import io.micronaut.security.rules.SecurityRule;
import io.micronaut.serde.annotation.Serdeable;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Access reviews. Admins start, follow, close and cancel them under {@code /api/admin/access-reviews}; anyone answers
 * their own items (and admins identities' items, or a person's with a note) at {@code /api/access-reviews}.
 */
@Controller
@Produces(MediaType.APPLICATION_JSON)
@Secured(SecurityRule.IS_AUTHENTICATED)
@ExecuteOn(TaskExecutors.BLOCKING)
public class AccessReviewsApiController {

    @Serdeable
    public record StartReviewRequest(String name, String scope, @Nullable String source, Instant deadline,
                                     String deadlineAction) {
    }

    @Serdeable
    public record PreviewDto(int credentials, int owners, int identityCredentials) {
    }

    @Serdeable
    public record ReviewDto(String id, String name, String scope, @Nullable String source, Instant deadline,
                            String deadlineAction, String status, String startedBy, Instant startedAt,
                            @Nullable String closedBy, @Nullable Instant closedAt, int items, int answered,
                            Map<String, Long> counts) {
    }

    @Serdeable
    public record ItemDto(String id, String ownerId, String ownerName, boolean ownerIdentity, ItemSnapshot snapshot,
                          String status, @Nullable String decidedBy, boolean decidedForOwner,
                          @Nullable Instant decidedAt, @Nullable String note, @Nullable String outcome) {
    }

    @Serdeable
    public record ReviewDetailDto(ReviewDto review, @Nullable ReviewSummary summary, List<ItemDto> items) {
    }

    @Serdeable
    public record MyItemDto(String reviewId, String reviewName, Instant deadline, String deadlineAction,
                            ItemDto item) {
    }

    @Serdeable
    public record DecisionRequest(String decision, @Nullable String note) {
    }

    private final ApiSupport api;
    private final AccessReviewService reviews;
    private final dev.credroster.org.OrganizationService organizations;

    public AccessReviewsApiController(ApiSupport api, AccessReviewService reviews,
                                      dev.credroster.org.OrganizationService organizations) {
        this.api = api;
        this.reviews = reviews;
        this.organizations = organizations;
    }

    // ---- admins ----

    @Get("/api/admin/access-reviews")
    public List<ReviewDto> list(HttpRequest<?> request, Authentication authentication) {
        Principal admin = admin(request, authentication);
        Function<UUID, String> names = names(admin);
        return reviews.list(admin).stream().map(r -> toDto(r, reviews.get(admin, r.id()).items(), names)).toList();
    }

    @Get("/api/admin/access-reviews/preview")
    public PreviewDto preview(HttpRequest<?> request, Authentication authentication, @QueryValue String scope,
                              @QueryValue @Nullable String source) {
        AccessReviewService.Preview p = reviews.preview(admin(request, authentication), scope(scope), source);
        return new PreviewDto(p.credentials(), p.owners(), p.identityCredentials());
    }

    @Post("/api/admin/access-reviews")
    public HttpResponse<ReviewDetailDto> start(HttpRequest<?> request, Authentication authentication,
                                               @Body StartReviewRequest body) {
        Principal admin = admin(request, authentication);
        AccessReviewService.Detail started = reviews.start(admin, new AccessReviewService.StartInput(body.name(),
                scope(body.scope()), body.source(), body.deadline(), action(body.deadlineAction())));
        return HttpResponse.created(toDto(admin, started));
    }

    @Get("/api/admin/access-reviews/{id}")
    public ReviewDetailDto get(HttpRequest<?> request, Authentication authentication, @PathVariable UUID id) {
        Principal admin = admin(request, authentication);
        return toDto(admin, reviews.get(admin, id));
    }

    @Post("/api/admin/access-reviews/{id}/close")
    public ReviewDetailDto close(HttpRequest<?> request, Authentication authentication, @PathVariable UUID id) {
        Principal admin = admin(request, authentication);
        return toDto(admin, reviews.closeNow(admin, id));
    }

    @Post("/api/admin/access-reviews/{id}/cancel")
    public ReviewDetailDto cancel(HttpRequest<?> request, Authentication authentication, @PathVariable UUID id) {
        Principal admin = admin(request, authentication);
        return toDto(admin, reviews.cancel(admin, id));
    }

    // ---- everyone ----

    /** The signed-in person's own items in open reviews. */
    @Get("/api/access-reviews/mine")
    public List<MyItemDto> mine(HttpRequest<?> request, Authentication authentication) {
        Principal principal = api.principal(request, authentication);
        Function<UUID, String> names = names(principal);
        return reviews.mine(principal).stream().map(o -> new MyItemDto(o.review().id().toString(), o.review().name(),
                o.review().deadline(), o.review().deadlineAction().name(), toDto(o.item(), names))).toList();
    }

    @Post("/api/access-reviews/items/{id}/decision")
    public ItemDto decide(HttpRequest<?> request, Authentication authentication, @PathVariable UUID id,
                         @Body DecisionRequest body) {
        Principal principal = api.principal(request, authentication);
        AccessReviewService.Decision decision;
        try {
            decision = AccessReviewService.Decision.valueOf(String.valueOf(body.decision()).toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw CredrosterException.invalid("The decision must be CONFIRM or REVOKE.");
        }
        return toDto(reviews.decide(principal, id, decision, body.note()), names(principal));
    }

    // ---- helpers ----

    private Principal admin(HttpRequest<?> request, Authentication authentication) {
        Principal principal = api.principal(request, authentication);
        principal.requireAdmin();
        return principal;
    }

    private Function<UUID, String> names(Principal principal) {
        Map<UUID, String> byId = organizations.allUsers(principal.org().id()).stream()
                .collect(Collectors.toMap(OrganizationUser::id, OrganizationUser::name, (a, b) -> a));
        return id -> id == null ? null : byId.getOrDefault(id, id.toString());
    }

    private ReviewDetailDto toDto(Principal admin, AccessReviewService.Detail detail) {
        Function<UUID, String> names = names(admin);
        return new ReviewDetailDto(toDto(detail.review(), detail.items(), names),
                reviews.summaryOf(detail.review()).orElse(null),
                detail.items().stream().map(i -> toDto(i, names))
                        .sorted(java.util.Comparator.comparing(ItemDto::ownerName, String.CASE_INSENSITIVE_ORDER)
                                .thenComparing(i -> i.snapshot().specName(), String.CASE_INSENSITIVE_ORDER))
                        .toList());
    }

    private static ReviewDto toDto(AccessReview r, List<AccessReviewItem> items, Function<UUID, String> names) {
        Map<String, Long> counts = new TreeMap<>(items.stream()
                .collect(Collectors.groupingBy(i -> i.status().name(), Collectors.counting())));
        int answered = (int) items.stream().filter(i -> i.decidedBy() != null).count();
        return new ReviewDto(r.id().toString(), r.name(), r.scope().name(), r.scopeSource(), r.deadline(),
                r.deadlineAction().name(), r.status().name(), names.apply(r.startedBy()), r.startedAt(),
                names.apply(r.closedBy()), r.closedAt(), items.size(), answered, counts);
    }

    private ItemDto toDto(AccessReviewItem i, Function<UUID, String> names) {
        ItemSnapshot snapshot = reviews.snapshotOf(i);
        return new ItemDto(i.id().toString(), i.ownerId().toString(), snapshot.ownerName(), snapshot.ownerIdentity(),
                snapshot, i.status().name(), names.apply(i.decidedBy()),
                i.decidedBy() != null && !i.decidedBy().equals(i.ownerId()) && !snapshot.ownerIdentity(),
                i.decidedAt(), i.note(), i.outcome());
    }

    private static AccessReview.Scope scope(String value) {
        try {
            return AccessReview.Scope.valueOf(String.valueOf(value).toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw CredrosterException.invalid("The scope must be ALL or SOURCE.");
        }
    }

    private static AccessReview.DeadlineAction action(String value) {
        try {
            return AccessReview.DeadlineAction.valueOf(String.valueOf(value).toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw CredrosterException.invalid("Choose what happens to unanswered items at the deadline: REVOKE or FLAG.");
        }
    }
}
