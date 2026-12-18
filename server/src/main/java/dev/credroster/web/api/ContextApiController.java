package dev.credroster.web.api;

import dev.credroster.notification.NotificationService;
import dev.credroster.org.AccessService;
import dev.credroster.team.TeamService;
import dev.credroster.web.api.ApiDtos.ContextTeam;
import dev.credroster.org.OrganizationUser;
import dev.credroster.org.Principal;
import dev.credroster.web.CredrosterVersion;
import dev.credroster.web.api.ApiDtos.ActingAs;
import dev.credroster.web.api.ApiDtos.Context;
import io.micronaut.context.annotation.Value;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.MediaType;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Get;
import io.micronaut.http.annotation.Produces;
import io.micronaut.http.annotation.QueryValue;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.micronaut.security.annotation.Secured;
import io.micronaut.security.authentication.Authentication;
import io.micronaut.security.rules.SecurityRule;

/** The header of every organization page: whose organization, who is signed in, and who they are acting as. */
@Controller("/api/context")
@Produces(MediaType.APPLICATION_JSON)
@Secured(SecurityRule.IS_AUTHENTICATED)
@ExecuteOn(TaskExecutors.BLOCKING)
public class ContextApiController {

    private final ApiSupport api;
    private final NotificationService notifications;
    private final CredrosterVersion version;
    private final String sourceUrl;
    private final TeamService teams;
    private final AccessService access;

    public ContextApiController(ApiSupport api, NotificationService notifications, CredrosterVersion version,
                                @Value("${credroster.source-url:`https://github.com/credroster/credroster`}")
                                String sourceUrl, TeamService teams, AccessService access) {
        this.teams = teams;
        this.access = access;
        this.api = api;
        this.notifications = notifications;
        this.version = version;
        this.sourceUrl = sourceUrl;
    }

    @Get
    public Context context(HttpRequest<?> request, Authentication authentication, @QueryValue @Nullable String as) {
        Principal principal = api.principal(request, authentication);
        OrganizationUser subject = api.subject(principal, as);
        boolean acting = !subject.id().equals(principal.user().id());
        return new Context(principal.org().name(), principal.org().code(), principal.user().name(),
                principal.admin(),
                acting ? new ActingAs(subject.id().toString(), subject.name(), subject.type().name(),
                        access.canManageValues(principal, subject)) : null,
                principal.org().contactName(), principal.org().contactEmail(),
                notifications.openNoticeCount(principal), version.get(), sourceUrl,
                teams.list(principal).stream().filter(TeamService.View::member)
                        .map(v -> new ContextTeam(v.team().userId().toString(), v.team().key(), v.owner().name(),
                                v.teamAdmin())).toList());
    }
}
