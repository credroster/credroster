package dev.credroster.team;

import dev.credroster.audit.AuditAction;
import dev.credroster.audit.AuditEvent;
import dev.credroster.audit.AuditService;
import dev.credroster.org.Organization;
import dev.credroster.org.OrganizationUser;
import dev.credroster.org.OrganizationUserRepository;
import dev.credroster.org.TeamRoles;
import dev.credroster.org.UserStatus;
import dev.credroster.org.UserType;
import dev.credroster.scim.ScimGroupMember;
import dev.credroster.scim.ScimGroupMemberRepository;
import dev.credroster.org.UserDeactivated;
import io.micronaut.runtime.event.annotation.EventListener;
import io.micronaut.security.authentication.Authentication;
import io.micronaut.transaction.annotation.Transactional;
import jakarta.inject.Singleton;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Who is in which team: only what the identity provider says. A team that follows a SCIM group has that group's members,
 * changed by SCIM at once; any other team has the people whose sign-in claims carry its value, as of their sign-in.
 * Credroster stores no members. It does keep who it last saw in each team ({@link TeamMemberSeen}), creates a team the
 * first time a value the rule matches appears, and ends a team admin's role when it sees them leave the team.
 */
@Singleton
public class TeamMembership {

    /** How often a person seen in a team again moves their "seen at" forward; less often saves a write per request. */
    static final Duration SEEN_REFRESH = Duration.ofHours(1);
    static final String LEFT_THE_TEAM = "left the team";

    private final TeamRepository teams;
    private final TeamAdminRepository admins;
    private final TeamMemberSeenRepository seen;
    private final TeamSettingsRepository settings;
    private final ScimGroupMemberRepository scimMembers;
    private final OrganizationUserRepository users;
    private final AuditService audit;
    private final Clock clock;

    public TeamMembership(TeamRepository teams, TeamAdminRepository admins, TeamMemberSeenRepository seen,
                          TeamSettingsRepository settings, ScimGroupMemberRepository scimMembers,
                          OrganizationUserRepository users, AuditService audit, Clock clock) {
        this.teams = teams;
        this.admins = admins;
        this.seen = seen;
        this.settings = settings;
        this.scimMembers = scimMembers;
        this.users = users;
        this.audit = audit;
        this.clock = clock;
    }

    public TeamRule rule(UUID organizationId) {
        return settings.findById(organizationId).map(TeamRule::of).orElse(TeamRule.OFF);
    }

    /**
     * A signed-in request: creates a team for each value the rule matches that has none, records who Credroster saw in
     * which team, ends team admin roles of teams the person left, and returns the person's teams now.
     */
    @Transactional
    public TeamRoles signedIn(Organization org, OrganizationUser person, Authentication authentication) {
        TeamRule rule = rule(org.id());
        if (!rule.enabled() || !person.isPerson() || !person.isActive()) {
            return TeamRoles.NONE;
        }
        List<String> values = rule.values(authentication);
        for (String value : values) {
            if (teams.findByOrganizationIdAndClaimValue(org.id(), value).isEmpty()) {
                create(org.id(), rule, value, null, person.id(), TeamMemberSeen.SIGN_IN);
            }
        }
        TeamRoles roles = roles(org.id(), person, rule, values);
        recordSignIn(org.id(), person, roles);
        return roles;
    }

    /**
     * A person's teams from claim values collected earlier (a CLI session keeps those of the browser session that
     * approved it), checked against the rule and the teams as they are now. Writes nothing.
     */
    public TeamRoles roles(UUID organizationId, OrganizationUser person, Collection<String> values) {
        TeamRule rule = rule(organizationId);
        if (!rule.enabled() || !person.isPerson() || !person.isActive()) {
            return TeamRoles.NONE;
        }
        return roles(organizationId, person, rule, rule.filter(values));
    }

    private TeamRoles roles(UUID organizationId, OrganizationUser person, TeamRule rule, List<String> values) {
        Set<UUID> activeTeams = users.findByOrganizationIdAndTypeOrderByName(organizationId, UserType.TEAM).stream()
                .filter(OrganizationUser::isActive).map(OrganizationUser::id).collect(Collectors.toSet());
        Set<UUID> scimGroups = scimMembers.findByUserId(person.id()).stream().map(ScimGroupMember::groupId)
                .collect(Collectors.toSet());
        Set<String> held = Set.copyOf(values);
        Set<UUID> member = new LinkedHashSet<>();
        for (Team team : teams.findByOrganizationId(organizationId)) {
            if (!activeTeams.contains(team.userId())) {
                continue;
            }
            boolean in = team.followsScim() ? scimGroups.contains(team.scimGroupId()) : held.contains(team.claimValue());
            if (in) {
                member.add(team.userId());
            }
        }
        Set<UUID> admin = admins.findByUserId(person.id()).stream().map(TeamAdmin::teamId).filter(member::contains)
                .collect(Collectors.toSet());
        return new TeamRoles(member, admin, values);
    }

    /** Records the sign-in's view of the teams that follow sign-in claims; SCIM-led teams are recorded by SCIM. */
    private void recordSignIn(UUID organizationId, OrganizationUser person, TeamRoles roles) {
        Map<UUID, Team> claimTeams = new HashMap<>();
        teams.findByOrganizationId(organizationId).stream().filter(t -> !t.followsScim())
                .forEach(t -> claimTeams.put(t.userId(), t));
        Map<UUID, TeamMemberSeen> rows = new HashMap<>();
        seen.findByUserId(person.id()).forEach(r -> rows.put(r.teamId(), r));
        Instant now = clock.instant();
        for (UUID teamId : roles.member()) {
            if (claimTeams.containsKey(teamId)) {
                saw(organizationId, teamId, person.id(), rows.get(teamId), TeamMemberSeen.SIGN_IN, person.id(), now);
            }
        }
        for (TeamMemberSeen row : rows.values()) {
            Team team = claimTeams.get(row.teamId());
            if (team != null && !roles.isMember(team.userId()) && !inactive(team.userId())) {
                left(organizationId, row, TeamMemberSeen.SIGN_IN, person.id());
            }
        }
    }

    /**
     * The identity provider created or changed a SCIM group. A group whose name the rule matches makes or joins its team
     * (and the team follows the group by id from then on); the members of a team that follows a group are recorded.
     */
    @Transactional
    public void scimGroupChanged(UUID organizationId, UUID actorId, UUID groupId, String displayName,
                                 Collection<UUID> memberIds) {
        TeamRule rule = rule(organizationId);
        if (!rule.enabled()) {
            return;
        }
        String value = TeamRule.normalize(displayName);
        Team team = teams.findByScimGroupId(groupId).orElse(null);
        if (team != null) {
            if (value != null && !value.equals(team.claimValue())
                    && teams.findByOrganizationIdAndClaimValue(organizationId, value).isEmpty()) {
                // The group was renamed: the team keeps following it, and a sign-in with the new name finds this team.
                team = teams.update(team.withClaimValue(value));
            }
        } else {
            if (value == null || !rule.matches(value)) {
                return;
            }
            Optional<Team> named = teams.findByOrganizationIdAndClaimValue(organizationId, value);
            if (named.isPresent() && named.get().followsScim()) {
                return; // another SCIM group already leads the team with this name
            }
            if (named.isPresent()) {
                team = teams.update(named.get().linkedTo(groupId));
                audit.record(AuditEvent.of(organizationId, AuditAction.TEAM_SCIM_LINKED).actor(actorId)
                        .subject(team.userId()).target("team", team.userId()).with("team", team.key())
                        .with("group", displayName).with("linked", true).detail(team.key() + " follows " + displayName));
            } else {
                team = create(organizationId, rule, value, groupId, actorId, TeamMemberSeen.SCIM);
            }
        }
        recordScim(organizationId, team, memberIds, actorId);
    }

    /** The identity provider is deleting a SCIM group: its team goes back to the sign-in claims. */
    @Transactional
    public void scimGroupDeleted(UUID organizationId, UUID actorId, UUID groupId, String displayName) {
        teams.findByScimGroupId(groupId).ifPresent(team -> {
            teams.update(team.linkedTo(null));
            audit.record(AuditEvent.of(organizationId, AuditAction.TEAM_SCIM_LINKED).actor(actorId)
                    .subject(team.userId()).target("team", team.userId()).with("team", team.key())
                    .with("group", displayName).with("linked", false)
                    .detail(team.key() + " no longer follows " + displayName));
        });
    }

    private void recordScim(UUID organizationId, Team team, Collection<UUID> memberIds, UUID actorId) {
        Set<UUID> members = new HashSet<>();
        for (UUID id : memberIds) {
            users.findByIdAndOrganizationId(id, organizationId)
                    .filter(u -> u.isPerson() && u.isActive()).ifPresent(u -> members.add(u.id()));
        }
        Map<UUID, TeamMemberSeen> rows = new HashMap<>();
        seen.findByTeamId(team.userId()).forEach(r -> rows.put(r.userId(), r));
        Instant now = clock.instant();
        for (UUID userId : members) {
            saw(organizationId, team.userId(), userId, rows.get(userId), TeamMemberSeen.SCIM, actorId, now);
        }
        for (TeamMemberSeen row : rows.values()) {
            if (!members.contains(row.userId())) {
                left(organizationId, row, TeamMemberSeen.SCIM, actorId);
            }
        }
        // Team admins SCIM does not list are not in the team, whether or not they were ever recorded as seen.
        for (TeamAdmin a : admins.findByTeamId(team.userId())) {
            if (!members.contains(a.userId())) {
                removeAdmin(organizationId, a, actorId, LEFT_THE_TEAM);
            }
        }
    }

    private void saw(UUID organizationId, UUID teamId, UUID userId, TeamMemberSeen row, String source, UUID actorId,
                     Instant now) {
        if (row == null) {
            seen.save(new TeamMemberSeen(UUID.randomUUID(), teamId, userId, source, now));
            audit.record(AuditEvent.of(organizationId, AuditAction.TEAM_MEMBERSHIP_CHANGED).actor(actorId)
                    .subject(userId).target("team", teamId).with("team", keyOf(teamId)).with("change", "joined")
                    .with("source", source).detail("joined " + keyOf(teamId)));
        } else if (!row.source().equals(source) || row.seenAt().isBefore(now.minus(SEEN_REFRESH))) {
            seen.update(row.seen(source, now));
        }
    }

    private void left(UUID organizationId, TeamMemberSeen row, String source, UUID actorId) {
        seen.delete(row);
        audit.record(AuditEvent.of(organizationId, AuditAction.TEAM_MEMBERSHIP_CHANGED).actor(actorId)
                .subject(row.userId()).target("team", row.teamId()).with("team", keyOf(row.teamId()))
                .with("change", "left").with("source", source).detail("left " + keyOf(row.teamId())));
        admins.findByTeamIdAndUserId(row.teamId(), row.userId())
                .ifPresent(a -> removeAdmin(organizationId, a, actorId, LEFT_THE_TEAM));
    }

    /**
     * A deactivated person is in no team, so their team admin roles end. Who they were seen in is kept, for the
     * offboarding report.
     */
    @EventListener
    public void onDeactivated(UserDeactivated event) {
        for (TeamAdmin a : admins.findByUserId(event.userId())) {
            removeAdmin(event.organizationId(), a, event.actorId(), "deactivated");
        }
    }

    void removeAdmin(UUID organizationId, TeamAdmin assignment, UUID actorId, String reason) {
        admins.delete(assignment);
        audit.record(AuditEvent.of(organizationId, AuditAction.TEAM_ADMIN_REMOVED).actor(actorId)
                .subject(assignment.userId()).target("team", assignment.teamId())
                .with("team", keyOf(assignment.teamId())).with("reason", reason)
                .detail(keyOf(assignment.teamId()) + ": " + reason));
    }

    /** A team for a value nobody has yet: its owner row, then the team, under a lock so it is made once. */
    private Team create(UUID organizationId, TeamRule rule, String value, UUID scimGroupId, UUID actorId,
                        String source) {
        users.lock("team|" + organizationId + "|" + value);
        Optional<Team> raced = teams.findByOrganizationIdAndClaimValue(organizationId, value);
        if (raced.isPresent()) {
            return raced.get();
        }
        String base = rule.keyFor(value);
        String key = base;
        for (int n = 2; teams.findByOrganizationIdAndKey(organizationId, key).isPresent(); n++) {
            key = base + "-" + n;
        }
        Instant now = clock.instant();
        OrganizationUser owner = users.save(new OrganizationUser(UUID.randomUUID(), organizationId, value, null,
                UserType.TEAM, UserStatus.ACTIVE, false, now));
        Team team = teams.save(new Team(owner.id(), organizationId, key, value, scimGroupId, now));
        audit.record(AuditEvent.of(organizationId, AuditAction.TEAM_CREATED).actor(actorId).subject(owner.id())
                .target("team", owner.id()).with("team", key).with("value", value).with("source", source)
                .detail(key + " from " + value));
        return team;
    }

    private boolean inactive(UUID teamId) {
        return users.findById(teamId).map(u -> !u.isActive()).orElse(true);
    }

    private String keyOf(UUID teamId) {
        return teams.findById(teamId).map(Team::key).orElse(teamId.toString());
    }
}
