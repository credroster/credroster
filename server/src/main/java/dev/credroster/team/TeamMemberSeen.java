package dev.credroster.team;

import io.micronaut.data.annotation.Id;
import io.micronaut.data.annotation.MappedEntity;

import java.time.Instant;
import java.util.UUID;

/**
 * Credroster last saw this person in this team, at {@code seenAt}, from {@code source} ({@link #SIGN_IN} or
 * {@link #SCIM}). It never grants anything: membership is always what the identity provider says now.
 */
@MappedEntity("team_member_seen")
public record TeamMemberSeen(@Id UUID id, UUID teamId, UUID userId, String source, Instant seenAt) {

    public static final String SIGN_IN = "SIGN_IN";
    public static final String SCIM = "SCIM";

    public TeamMemberSeen seen(String newSource, Instant when) {
        return new TeamMemberSeen(id, teamId, userId, newSource, when);
    }
}
