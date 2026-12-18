package dev.credroster.web.api;

import dev.credroster.org.Principal;
import dev.credroster.org.UserStatus;
import dev.credroster.team.TeamRule;
import dev.credroster.team.TeamService;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.MediaType;
import io.micronaut.http.annotation.Body;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Get;
import io.micronaut.http.annotation.PathVariable;
import io.micronaut.http.annotation.Post;
import io.micronaut.http.annotation.Produces;
import io.micronaut.http.annotation.Put;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.micronaut.security.annotation.Secured;
import io.micronaut.security.authentication.Authentication;
import io.micronaut.security.rules.SecurityRule;
import io.micronaut.serde.annotation.Serdeable;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Teams: the rule that makes them (global admins), the teams themselves (every team for global admins, their own for
 * members), who was last seen in each, and team admins (assigned by global admins). Membership is the identity
 * provider's and cannot be changed here.
 */
@Controller("/api")
@Produces(MediaType.APPLICATION_JSON)
@Secured(SecurityRule.IS_AUTHENTICATED)
@ExecuteOn(TaskExecutors.BLOCKING)
public class TeamsApiController {

    private final ApiSupport api;
    private final TeamService teams;

    public TeamsApiController(ApiSupport api, TeamService teams) {
        this.api = api;
        this.teams = teams;
    }

    @Serdeable
    public record TeamRuleDto(boolean enabled, @Nullable String claim, @Nullable String prefix) {
    }

    @Serdeable
    public record TeamPersonDto(String id, String name, @Nullable String email, String source, Instant seenAt,
                                boolean teamAdmin) {
    }

    /**
     * {@code source}: SCIM when the team follows a SCIM group ({@code scimGroup}, its name), otherwise SIGN_IN (the
     * sign-in claims). {@code scimCandidates}: for global admins, the SCIM groups with the team's name it could follow.
     */
    @Serdeable
    public record TeamDto(String id, String key, String name, String value, String status, boolean active,
                          String source, boolean member, boolean teamAdmin, List<TeamPersonDto> admins,
                          int seenMembers, Instant createdAt, @Nullable String scimGroup,
                          List<ScimCandidateDto> scimCandidates) {
    }

    @Serdeable
    public record ScimCandidateDto(String id, String name, @Nullable String externalId, int members) {
    }

    /** The SCIM group to follow; null to stop following one. */
    @Serdeable
    public record ScimGroupRequest(@Nullable String groupId) {
    }

    @Serdeable
    public record NameRequest(@Nullable String name) {
    }

    @Serdeable
    public record StatusRequest(@Nullable String status) {
    }

    @Serdeable
    public record AdminRequest(@Nullable String userId) {
    }

    @Get("/admin/settings/teams")
    public TeamRuleDto rule(HttpRequest<?> request, Authentication authentication) {
        return toDto(teams.rule(api.principal(request, authentication)));
    }

    @Put("/admin/settings/teams")
    public TeamRuleDto saveRule(HttpRequest<?> request, Authentication authentication, @Body TeamRuleDto body) {
        return toDto(teams.saveRule(api.principal(request, authentication), body.enabled(), body.claim(),
                body.prefix()));
    }

    @Get("/teams")
    public List<TeamDto> list(HttpRequest<?> request, Authentication authentication) {
        return teams.list(api.principal(request, authentication)).stream().map(TeamsApiController::toDto).toList();
    }

    @Get("/teams/{id}")
    public TeamDto get(HttpRequest<?> request, Authentication authentication, @PathVariable UUID id) {
        return toDto(teams.get(api.principal(request, authentication), id));
    }

    @Get("/teams/{id}/members")
    public List<TeamPersonDto> members(HttpRequest<?> request, Authentication authentication, @PathVariable UUID id) {
        return teams.members(api.principal(request, authentication), id).stream().map(TeamsApiController::toDto)
                .toList();
    }

    @Post("/teams/{id}/name")
    public TeamDto rename(HttpRequest<?> request, Authentication authentication, @PathVariable UUID id,
                          @Body NameRequest body) {
        return toDto(teams.rename(api.principal(request, authentication), id, body.name()));
    }

    @Post("/teams/{id}/status")
    public TeamDto setStatus(HttpRequest<?> request, Authentication authentication, @PathVariable UUID id,
                             @Body StatusRequest body) {
        UserStatus status = "ACTIVE".equals(body.status()) ? UserStatus.ACTIVE : UserStatus.DEACTIVATED;
        return toDto(teams.setStatus(api.principal(request, authentication), id, status));
    }

    @Post("/teams/{id}/admins")
    public TeamDto assignAdmin(HttpRequest<?> request, Authentication authentication, @PathVariable UUID id,
                               @Body AdminRequest body) {
        Principal admin = api.principal(request, authentication);
        UUID userId = ApiSupport.parse(body.userId());
        if (userId == null) {
            throw dev.credroster.common.CredrosterException.invalid("choose a person");
        }
        return toDto(teams.assignAdmin(admin, id, userId));
    }

    @Post("/teams/{id}/admins/{userId}/remove")
    public TeamDto removeAdmin(HttpRequest<?> request, Authentication authentication, @PathVariable UUID id,
                               @PathVariable UUID userId) {
        return toDto(teams.removeAdmin(api.principal(request, authentication), id, userId));
    }

    @Post("/teams/{id}/scim-group")
    public TeamDto followScim(HttpRequest<?> request, Authentication authentication, @PathVariable UUID id,
                              @Body ScimGroupRequest body) {
        return toDto(teams.followScim(api.principal(request, authentication), id, ApiSupport.parse(body.groupId())));
    }

    static TeamRuleDto toDto(TeamRule rule) {
        return new TeamRuleDto(rule.enabled(), rule.claim(), rule.prefix());
    }

    static TeamDto toDto(TeamService.View v) {
        return new TeamDto(v.team().userId().toString(), v.team().key(), v.owner().name(), v.team().claimValue(),
                v.owner().status().name(), v.owner().isActive(), v.team().followsScim() ? "SCIM" : "SIGN_IN",
                v.member(), v.teamAdmin(), v.admins().stream().map(TeamsApiController::toDto).toList(),
                v.seenMembers(), v.team().createdAt(), v.scimGroup(),
                v.scimCandidates().stream().map(c -> new ScimCandidateDto(c.id().toString(), c.name(),
                        c.externalId(), c.members())).toList());
    }

    static TeamPersonDto toDto(TeamService.Person p) {
        return new TeamPersonDto(p.user().id().toString(), p.user().name(), p.user().email(), p.source(),
                p.seenAt(), p.teamAdmin());
    }
}
