package dev.credroster.exchange;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.annotation.Body;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Delete;
import io.micronaut.http.annotation.Post;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.micronaut.security.annotation.Secured;
import io.micronaut.security.authentication.Authentication;
import io.micronaut.security.rules.SecurityRule;
import io.micronaut.serde.annotation.Serdeable;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

import java.time.Instant;
import java.util.UUID;

/**
 * The CLI's side of signing in with the browser: swap the code the browser handed back for a session token, and end
 * the session on {@code credroster logout}. The browser's side (approving the login) is in the browser API.
 */
@Tag(name = "CLI sessions")
@Controller("/api/v1/cli/session")
@ExecuteOn(TaskExecutors.BLOCKING)
public class CliSessionController {

    private final CliSessionService sessions;

    public CliSessionController(CliSessionService sessions) {
        this.sessions = sessions;
    }

    @Serdeable
    public record ExchangeRequest(@Nullable String code, @Nullable String verifier) {
    }

    @Serdeable
    public record SessionToken(String token, Instant expiry, String organization, String organizationName,
                               @Nullable String email, String name) {
    }

    /**
     * Anonymous by design: the one-time code and the PKCE verifier together are the proof. The code was approved by a
     * signed-in person in the browser, and only the CLI that started the login knows the verifier.
     */
    @Operation(summary = "Swap an approved CLI login code and its PKCE verifier for a session token")
    @Post
    @Secured(SecurityRule.IS_ANONYMOUS)
    public HttpResponse<SessionToken> exchange(@Body ExchangeRequest body) {
        CliSessionService.Created created = sessions.exchange(body.code(), body.verifier());
        return HttpResponse.ok(new SessionToken(created.value(), created.session().expiry(),
                        created.organization().code(), created.organization().name(), created.user().email(),
                        created.user().name()))
                .header("Cache-Control", "no-store");
    }

    @Operation(summary = "End the CLI session presented as the bearer token")
    @Delete
    @Secured(MachineAuthenticationFetcher.ROLE)
    public HttpResponse<?> logout(Authentication authentication) {
        if (!"session".equals(authentication.getAttributes().get("kind"))) {
            return HttpResponse.badRequest(java.util.Map.of("message", "only a CLI session can log itself out"));
        }
        sessions.logout(UUID.fromString(String.valueOf(authentication.getAttributes().get("cliSessionId"))));
        return HttpResponse.noContent();
    }
}
