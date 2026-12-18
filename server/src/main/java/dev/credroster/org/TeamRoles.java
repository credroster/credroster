package dev.credroster.org;

import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * The teams a signed-in person is in, as the identity provider says now, and the ones they are a team admin of (only
 * ever teams they are in). {@code claims} are the values of the session's claims that the team rule matched, kept so a
 * CLI session the person approves can carry them.
 */
public record TeamRoles(Set<UUID> member, Set<UUID> admin, List<String> claims) {

    public static final TeamRoles NONE = new TeamRoles(Set.of(), Set.of(), List.of());

    public TeamRoles {
        member = Set.copyOf(member);
        admin = Set.copyOf(admin);
        claims = List.copyOf(claims);
        if (!member.containsAll(admin)) {
            throw new IllegalArgumentException("a team admin must be in the team");
        }
    }

    public boolean isMember(UUID teamId) {
        return member.contains(teamId);
    }

    public boolean isAdmin(UUID teamId) {
        return admin.contains(teamId);
    }
}
