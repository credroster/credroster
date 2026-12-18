package dev.credroster.web.api;

import dev.credroster.exchange.CliSessionService;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.MediaType;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.PathVariable;
import io.micronaut.http.annotation.Post;
import io.micronaut.http.annotation.Produces;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.micronaut.security.annotation.Secured;
import io.micronaut.security.authentication.Authentication;
import io.micronaut.security.rules.SecurityRule;
import io.micronaut.serde.annotation.Serdeable;

import java.util.UUID;

/**
 * An admin ends a person's browser and CLI sessions without deactivating them, so their next sign-in brings what the
 * identity provider says now. The runbook step after removing someone from a group when the identity provider does
 * not use SCIM.
 */
@Controller("/api/admin/users")
@Produces(MediaType.APPLICATION_JSON)
@Secured(SecurityRule.IS_AUTHENTICATED)
@ExecuteOn(TaskExecutors.BLOCKING)
public class UserSessionsApiController {

    private final ApiSupport api;
    private final CliSessionService sessions;

    public UserSessionsApiController(ApiSupport api, CliSessionService sessions) {
        this.api = api;
        this.sessions = sessions;
    }

    @Serdeable
    public record EndedDto(long browserSessions, int cliSessions) {
    }

    @Post("/{id}/end-sessions")
    public EndedDto endSessions(HttpRequest<?> request, Authentication authentication, @PathVariable UUID id) {
        CliSessionService.Ended ended = sessions.endAll(api.principal(request, authentication), id);
        return new EndedDto(ended.browserSessions(), ended.cliSessions());
    }
}
