package dev.credroster.team;

import dev.credroster.audit.AuditAction;
import dev.credroster.audit.AuditEvent;
import dev.credroster.audit.AuditService;
import dev.credroster.common.CredrosterException;
import dev.credroster.org.OrganizationService;
import dev.credroster.org.OrganizationUser;
import dev.credroster.org.OrganizationUserRepository;
import dev.credroster.org.Principal;
import dev.credroster.org.UserStatus;
import dev.credroster.org.UserType;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.transaction.annotation.Transactional;
import jakarta.inject.Singleton;

import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Teams as global admins and members see them: the team rule, the teams, who was last seen in each, and team admins.
 * Membership itself is the identity provider's ({@link TeamMembership}); nothing here adds or removes members.
 */
@Singleton
public class TeamService {

    static final int MAX_CLAIM = 200;
    static final int MAX_PREFIX = 100;

    private final TeamRepository teams;
    private final TeamAdminRepository admins;
    private final TeamMemberSeenRepository seen;
    private final TeamSettingsRepository settings;
    private final TeamMembership membership;
    private final OrganizationUserRepository users;
    private final OrganizationService organizations;
    private final AuditService audit;
    private final Clock clock;

    public TeamService(TeamRepository teams, TeamAdminRepository admins, TeamMemberSeenRepository seen,
                       TeamSettingsRepository settings, TeamMembership membership, OrganizationUserRepository users,
                       OrganizationService organizations, AuditService audit, Clock clock) {
        this.teams = teams;
        this.admins = admins;
        this.seen = seen;
        this.settings = settings;
        this.membership = membership;
        this.users = users;
        this.organizations = organizations;
        this.audit = audit;
        this.clock = clock;
    }

    /** A team with what the caller may know about it. */
    public record View(Team team, OrganizationUser owner, boolean member, boolean teamAdmin, List<Person> admins,
                       int seenMembers) {
    }

    /** A person last seen in a team, and whether they are its team admin. */
    public record Person(OrganizationUser user, String source, Instant seenAt, boolean teamAdmin) {
    }

    // ---- the team rule ----

    public TeamRule rule(Principal admin) {
        admin.requireAdmin();
        return membership.rule(admin.org().id());
    }

    @Transactional
    public TeamRule saveRule(Principal admin, boolean enabled, @Nullable String claim, @Nullable String prefix) {
        admin.requireAdmin();
        String c = claim == null || claim.isBlank() ? null : claim.trim();
        String p = prefix == null || prefix.isBlank() ? null : prefix.trim();
        if (c != null && c.length() > MAX_CLAIM) {
            throw CredrosterException.invalid("the claim name is too long");
        }
        if (p != null && p.length() > MAX_PREFIX) {
            throw CredrosterException.invalid("the prefix is too long");
        }
        TeamSettings row = new TeamSettings(admin.org().id(), enabled, c, p, clock.instant());
        if (settings.existsById(row.organizationId())) {
            settings.update(row);
        } else {
            settings.save(row);
        }
        audit.record(AuditEvent.of(admin.org().id(), AuditAction.TEAM_SETTINGS_CHANGED).actor(admin.user().id())
                .with("enabled", enabled).with("claim", c).with("prefix", p)
                .detail((enabled ? "on" : "off") + ", claim " + (c == null ? "groups" : c)
                        + ", prefix " + (p == null ? "(any)" : p)));
        return TeamRule.of(row);
    }

    // ---- teams ----

    /** Every team for a global admin; for anyone else, the teams they are in. */
    public List<View> list(Principal principal) {
        Map<UUID, OrganizationUser> owners = users.findByOrganizationIdAndTypeOrderByName(principal.org().id(),
                UserType.TEAM).stream().collect(Collectors.toMap(OrganizationUser::id, Function.identity()));
        return teams.findByOrganizationId(principal.org().id()).stream()
                .filter(t -> principal.admin() || principal.teams().isMember(t.userId()))
                .filter(t -> owners.containsKey(t.userId()))
                .map(t -> view(principal, t, owners.get(t.userId())))
                .sorted(Comparator.comparing((View v) -> v.owner().name(), String.CASE_INSENSITIVE_ORDER))
                .toList();
    }

    /** A team, for a global admin or one of its members; anyone else gets "not found". */
    public View get(Principal principal, UUID teamId) {
        Team team = visible(principal, teamId);
        return view(principal, team, owner(team));
    }

    /** Who was last seen in the team. For a global admin or a member. */
    public List<Person> members(Principal principal, UUID teamId) {
        Team team = visible(principal, teamId);
        java.util.Set<UUID> teamAdmins = admins.findByTeamId(team.userId()).stream().map(TeamAdmin::userId)
                .collect(Collectors.toSet());
        return seen.findByTeamId(team.userId()).stream()
                .flatMap(r -> users.findById(r.userId()).stream()
                        .map(u -> new Person(u, r.source(), r.seenAt(), teamAdmins.contains(u.id()))))
                .sorted(Comparator.comparing((Person p) -> p.user().name(), String.CASE_INSENSITIVE_ORDER))
                .toList();
    }

    @Transactional
    public View rename(Principal admin, UUID teamId, String name) {
        admin.requireAdmin();
        Team team = existing(admin, teamId);
        OrganizationUser renamed = organizations.rename(admin, team.userId(), name);
        return view(admin, team, renamed);
    }

    /** Deactivating a team stops its shared credentials being served and ends its membership until reactivated. */
    @Transactional
    public View setStatus(Principal admin, UUID teamId, UserStatus status) {
        admin.requireAdmin();
        Team team = existing(admin, teamId);
        OrganizationUser updated = organizations.setStatus(admin, team.userId(), status);
        return view(admin, team, updated);
    }

    /** A global admin makes someone last seen in the team its team admin. */
    @Transactional
    public View assignAdmin(Principal admin, UUID teamId, UUID userId) {
        admin.requireAdmin();
        Team team = existing(admin, teamId);
        OrganizationUser person = organizations.findPerson(admin.org().id(), userId)
                .orElseThrow(() -> CredrosterException.notFound("person"));
        if (!person.isActive()) {
            throw CredrosterException.invalid(person.name() + " is deactivated");
        }
        boolean seenInTeam = seen.findByTeamId(team.userId()).stream().anyMatch(r -> r.userId().equals(userId));
        if (!seenInTeam) {
            throw CredrosterException.invalid(person.name() + " is not in this team as far as Credroster has seen. "
                    + "Only a member can be its team admin; they are seen when they sign in, or through SCIM.");
        }
        if (admins.findByTeamIdAndUserId(team.userId(), userId).isEmpty()) {
            admins.save(new TeamAdmin(UUID.randomUUID(), team.userId(), userId, admin.user().id(), clock.instant()));
            audit.record(AuditEvent.of(admin.org().id(), AuditAction.TEAM_ADMIN_ASSIGNED).actor(admin.user().id())
                    .subject(userId).target("team", team.userId()).with("team", team.key()).detail(team.key()));
        }
        return view(admin, team, owner(team));
    }

    @Transactional
    public View removeAdmin(Principal admin, UUID teamId, UUID userId) {
        admin.requireAdmin();
        Team team = existing(admin, teamId);
        admins.findByTeamIdAndUserId(team.userId(), userId)
                .ifPresent(a -> membership.removeAdmin(admin.org().id(), a, admin.user().id(), "removed by an admin"));
        return view(admin, team, owner(team));
    }

    /** The team by its key, if it exists and is active. Used by the machine API's {@code ?team=}. */
    public Optional<Team> activeByKey(UUID organizationId, String key) {
        return teams.findByOrganizationIdAndKey(organizationId, key)
                .filter(t -> users.findById(t.userId()).map(OrganizationUser::isActive).orElse(false));
    }

    public Optional<Team> find(UUID teamId) {
        return teams.findById(teamId);
    }

    private View view(Principal principal, Team team, OrganizationUser owner) {
        List<Person> teamAdmins = admins.findByTeamId(team.userId()).stream()
                .flatMap(a -> users.findById(a.userId()).stream()
                        .map(u -> new Person(u, "", a.assignedAt(), true)))
                .sorted(Comparator.comparing((Person p) -> p.user().name(), String.CASE_INSENSITIVE_ORDER))
                .toList();
        return new View(team, owner, principal.teams().isMember(team.userId()),
                principal.teams().isAdmin(team.userId()), teamAdmins, seen.findByTeamId(team.userId()).size());
    }

    private Team visible(Principal principal, UUID teamId) {
        Team team = existing(principal, teamId);
        if (!principal.admin() && !principal.teams().isMember(team.userId())) {
            throw CredrosterException.notFound("team");
        }
        return team;
    }

    private Team existing(Principal principal, UUID teamId) {
        return teams.findById(teamId).filter(t -> t.organizationId().equals(principal.org().id()))
                .orElseThrow(() -> CredrosterException.notFound("team"));
    }

    private OrganizationUser owner(Team team) {
        return users.findById(team.userId()).orElseThrow(() -> CredrosterException.notFound("team"));
    }
}
