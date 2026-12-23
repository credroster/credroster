package dev.credroster.scim;

import dev.credroster.audit.AuditAction;
import dev.credroster.audit.AuditEvent;
import dev.credroster.audit.AuditService;
import dev.credroster.common.CredrosterException;
import dev.credroster.org.OrganizationUser;
import dev.credroster.org.Principal;
import dev.credroster.team.TeamMembership;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.transaction.annotation.Transactional;
import jakarta.inject.Singleton;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * What the identity provider wrote over SCIM besides the people themselves: which people it provisions (with its own
 * id for them, the {@code externalId}), and its groups with their members, kept so the identity provider reads back
 * what it wrote and its sync settles. A group whose name the team rule matches is a team's: the team follows it by id,
 * and its members are the team's members ({@link TeamMembership}). Other groups grant nothing.
 */
@Singleton
public class ScimDirectory {

    /** A group and its members' user ids. */
    public record Group(ScimGroup group, List<UUID> members) {
    }

    private final ScimUserRepository users;
    private final ScimGroupRepository groups;
    private final ScimGroupMemberRepository members;
    private final AuditService audit;
    private final Clock clock;
    private final TeamMembership teams;

    public ScimDirectory(ScimUserRepository users, ScimGroupRepository groups, ScimGroupMemberRepository members,
                         AuditService audit, Clock clock, TeamMembership teams) {
        this.teams = teams;
        this.users = users;
        this.groups = groups;
        this.members = members;
        this.audit = audit;
        this.clock = clock;
    }

    // ---- people ----

    /** The people provisioned over SCIM, by user id. */
    public Map<UUID, ScimUser> links(UUID organizationId) {
        return users.findByOrganizationId(organizationId).stream()
                .collect(Collectors.toMap(ScimUser::userId, Function.identity()));
    }

    public Optional<ScimUser> link(UUID userId) {
        return users.findById(userId);
    }

    public Optional<ScimUser> byExternalId(UUID organizationId, String externalId) {
        return users.findByOrganizationIdAndExternalId(organizationId, externalId);
    }

    /** Refuses an externalId the identity provider already gave someone else. */
    public void requireFreeExternalId(UUID organizationId, @Nullable String externalId, @Nullable UUID userId) {
        if (externalId == null) {
            return;
        }
        users.findByOrganizationIdAndExternalId(organizationId, externalId)
                .filter(other -> !other.userId().equals(userId))
                .ifPresent(other -> {
                    throw CredrosterException.conflict("the externalId " + externalId + " belongs to another person");
                });
    }

    /**
     * Marks a person as provisioned over SCIM, recording the identity provider's id for them when it sends one.
     * {@code created} is true when SCIM has just created them; otherwise a new link is audited, since it puts a person
     * who was already in Credroster under the identity provider's control.
     */
    @Transactional
    public ScimUser link(Principal actor, OrganizationUser person, @Nullable String externalId, boolean created) {
        requireFreeExternalId(actor.org().id(), externalId, person.id());
        Optional<ScimUser> existing = users.findById(person.id());
        if (existing.isPresent()) {
            ScimUser link = existing.get();
            if (externalId == null || externalId.equals(link.externalId())) {
                return link;
            }
            return users.update(link.withExternalId(externalId));
        }
        ScimUser link = users.save(new ScimUser(person.id(), actor.org().id(), externalId, clock.instant()));
        if (!created) {
            audit.record(AuditEvent.of(actor.org().id(), AuditAction.SCIM_USER_LINKED).actor(actor.user().id())
                    .subject(person.id()).target("user", person.id()).with("email", person.email())
                    .with("externalId", externalId).detail(person.email()));
        }
        return link;
    }

    /** After a SCIM delete: the person is no longer the identity provider's, and leaves its groups. */
    @Transactional
    public void unlink(UUID userId) {
        members.deleteByUserId(userId);
        if (users.existsById(userId)) {
            users.deleteById(userId);
        }
    }

    // ---- groups ----

    public List<Group> groups(UUID organizationId) {
        return withMembers(groups.findByOrganizationIdOrderByDisplayName(organizationId));
    }

    public Optional<Group> group(UUID organizationId, UUID id) {
        return groups.findByIdAndOrganizationId(id, organizationId).map(g -> withMembers(List.of(g)).getFirst());
    }

    public Optional<Group> groupByExternalId(UUID organizationId, String externalId) {
        return groups.findByOrganizationIdAndExternalId(organizationId, externalId)
                .map(g -> withMembers(List.of(g)).getFirst());
    }

    @Transactional
    public Group create(Principal actor, @Nullable String externalId, String displayName, Collection<UUID> memberIds) {
        requireFreeGroupExternalId(actor.org().id(), externalId, null);
        Instant now = clock.instant();
        ScimGroup group = groups.save(new ScimGroup(UUID.randomUUID(), actor.org().id(), externalId, displayName, now,
                now));
        List<UUID> saved = saveMembers(group.id(), memberIds);
        audit.record(AuditEvent.of(actor.org().id(), AuditAction.SCIM_GROUP_CREATED).actor(actor.user().id())
                .target("group", group.id()).with("name", displayName).with("members", saved.size())
                .detail(displayName));
        teams.scimGroupChanged(actor.org().id(), actor.user().id(), group.id(), displayName, saved);
        return new Group(group, saved);
    }

    /**
     * Sets the group's name, externalId (kept when null) and members. Nothing is written or audited when nothing
     * changes, since identity providers resend whole groups on every sync.
     */
    @Transactional
    public Group replace(Principal actor, Group current, @Nullable String externalId, String displayName,
                         Collection<UUID> memberIds) {
        ScimGroup group = current.group();
        String newExternalId = externalId == null ? group.externalId() : externalId;
        requireFreeGroupExternalId(actor.org().id(), newExternalId, group.id());
        List<UUID> wanted = List.copyOf(new LinkedHashSet<>(memberIds));
        boolean sameMembers = Set.copyOf(wanted).equals(Set.copyOf(current.members()));
        if (sameMembers && displayName.equals(group.displayName())
                && Objects.equals(newExternalId, group.externalId())) {
            // Identity providers resend whole groups on every sync, so a rule set since the last change still finds
            // its teams here.
            teams.scimGroupChanged(actor.org().id(), actor.user().id(), group.id(), displayName, current.members());
            return current;
        }
        ScimGroup updated = groups.update(group.with(newExternalId, displayName, clock.instant()));
        List<UUID> saved = current.members();
        if (!sameMembers) {
            members.deleteByGroupId(group.id());
            saved = saveMembers(group.id(), wanted);
        }
        audit.record(AuditEvent.of(actor.org().id(), AuditAction.SCIM_GROUP_UPDATED).actor(actor.user().id())
                .target("group", group.id()).with("name", displayName).with("members", saved.size())
                .detail(displayName));
        teams.scimGroupChanged(actor.org().id(), actor.user().id(), group.id(), displayName, saved);
        return new Group(updated, saved);
    }

    @Transactional
    public void delete(Principal actor, Group group) {
        teams.scimGroupDeleted(actor.org().id(), actor.user().id(), group.group().id(), group.group().displayName());
        members.deleteByGroupId(group.group().id());
        groups.deleteById(group.group().id());
        audit.record(AuditEvent.of(actor.org().id(), AuditAction.SCIM_GROUP_DELETED).actor(actor.user().id())
                .target("group", group.group().id()).with("name", group.group().displayName())
                .detail(group.group().displayName()));
    }

    private void requireFreeGroupExternalId(UUID organizationId, @Nullable String externalId, @Nullable UUID groupId) {
        if (externalId == null) {
            return;
        }
        groups.findByOrganizationIdAndExternalId(organizationId, externalId)
                .filter(other -> !other.id().equals(groupId))
                .ifPresent(other -> {
                    throw CredrosterException.conflict("a group with the externalId " + externalId + " exists");
                });
    }

    private List<UUID> saveMembers(UUID groupId, Collection<UUID> memberIds) {
        List<UUID> saved = new ArrayList<>();
        for (UUID userId : new LinkedHashSet<>(memberIds)) {
            members.save(new ScimGroupMember(UUID.randomUUID(), groupId, userId));
            saved.add(userId);
        }
        return saved;
    }

    private List<Group> withMembers(List<ScimGroup> found) {
        if (found.isEmpty()) {
            return List.of();
        }
        Map<UUID, List<UUID>> byGroup = new HashMap<>();
        members.findByGroupIdIn(found.stream().map(ScimGroup::id).toList())
                .forEach(m -> byGroup.computeIfAbsent(m.groupId(), k -> new ArrayList<>()).add(m.userId()));
        return found.stream()
                .map(g -> new Group(g, List.copyOf(byGroup.getOrDefault(g.id(), List.of()))))
                .toList();
    }
}
