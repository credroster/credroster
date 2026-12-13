package dev.credroster.web.api;

import dev.credroster.exchange.CliSession;
import dev.credroster.exchange.CliSessionService;
import dev.credroster.org.Principal;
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
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.micronaut.security.annotation.Secured;
import io.micronaut.security.authentication.Authentication;
import io.micronaut.security.rules.SecurityRule;
import io.micronaut.serde.annotation.Serdeable;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * The person's CLI sessions: approving a {@code credroster login} in the browser, listing the sessions and ending one.
 * Always the signed-in person's own; an admin acting as an identity does not apply here.
 */
@Controller("/api/cli-sessions")
@Produces(MediaType.APPLICATION_JSON)
@Secured(SecurityRule.IS_AUTHENTICATED)
@ExecuteOn(TaskExecutors.BLOCKING)
public class CliSessionsApiController {

    private final ApiSupport api;
    private final CliSessionService sessions;
    private final Clock clock;

    public CliSessionsApiController(ApiSupport api, CliSessionService sessions, Clock clock) {
        this.api = api;
        this.sessions = sessions;
        this.clock = clock;
    }

    @Serdeable
    public record AuthorizeRequest(@Nullable String challenge, @Nullable String client) {
    }

    @Serdeable
    public record Authorized(String code, long hours) {
    }

    @Serdeable
    public record CliSessionDto(String id, String client, Instant createdAt, Instant expiry, @Nullable Instant lastUsedAt,
                                String status, boolean active) {
    }

    @Serdeable
    public record CliSessionsDto(List<CliSessionDto> sessions, long hours) {
    }

    @Get
    public CliSessionsDto list(HttpRequest<?> request, Authentication authentication) {
        Principal principal = api.principal(request, authentication);
        Instant now = clock.instant();
        return new CliSessionsDto(sessions.list(principal).stream().map(s -> toDto(s, now)).toList(),
                sessions.lifetime(principal.org()).toHours());
    }

    /** Approves a CLI login. The code goes back to the CLI (through its loopback address, or pasted by the person). */
    @Post("/authorize")
    public Authorized authorize(HttpRequest<?> request, Authentication authentication, @Body AuthorizeRequest body) {
        Principal principal = api.principal(request, authentication);
        return new Authorized(sessions.authorize(principal, body.challenge(), body.client()),
                sessions.lifetime(principal.org()).toHours());
    }

    @Post("/{id}/revoke")
    public HttpResponse<?> revoke(HttpRequest<?> request, Authentication authentication, @PathVariable UUID id) {
        sessions.revoke(api.principal(request, authentication), id);
        return HttpResponse.noContent();
    }

    private static CliSessionDto toDto(CliSession s, Instant now) {
        String status = s.status().name().equals("REVOKED") ? "REVOKED" : s.expiry().isAfter(now) ? "ACTIVE" : "EXPIRED";
        return new CliSessionDto(s.id().toString(), s.client(), s.createdAt(), s.expiry(), s.lastUsedAt(), status,
                status.equals("ACTIVE"));
    }
}
