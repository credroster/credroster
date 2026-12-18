package dev.credroster.org;

import dev.credroster.common.CredrosterException;
import io.micronaut.core.annotation.Nullable;
import jakarta.inject.Singleton;

import java.util.UUID;

/** Decides whose credentials a principal may act on. */
@Singleton
public class AccessService {

    private final OrganizationUserRepository users;

    public AccessService(OrganizationUserRepository users) {
        this.users = users;
    }

    /**
     * The user a request acts for: the principal themselves; for organization admins, an identity; for a team's
     * members (and organization admins), the team. Acting as a team only shows its credentials: adding, rotating and
     * revealing values are checked separately ({@link #canManageValues}, {@link #canReadValues}).
     * Credroster gives admins no way to read a person's values: they can act as identities and teams, never as people.
     * This covers Credroster's own roles only; whoever operates the secret store or runs Credroster can read values
     * outside it (see "Who can read values" in docs/guide/concepts.md, which also names the known gap through source
     * settings).
     */
    public OrganizationUser subject(Principal principal, @Nullable UUID subjectId) {
        if (subjectId == null || subjectId.equals(principal.user().id())) {
            return principal.user();
        }
        OrganizationUser subject = users.findByIdAndOrganizationId(subjectId, principal.org().id())
                .orElse(null);
        if (subject != null && subject.isTeam() && (principal.admin() || principal.teams().isMember(subject.id()))) {
            return subject;
        }
        principal.requireAdmin();
        if (subject == null) {
            throw CredrosterException.notFound("user");
        }
        if (!subject.isIdentity()) {
            throw CredrosterException.forbidden("admins can only act as identities and teams");
        }
        return subject;
    }

    /**
     * True if the principal may set values for the credential owner and reveal them: the owner; an admin for an
     * identity or a team; a team admin for their team.
     */
    public boolean canManageValues(Principal principal, OrganizationUser owner) {
        if (owner.id().equals(principal.user().id())) {
            return true;
        }
        if (principal.admin() && (owner.isIdentity() || owner.isTeam())) {
            return true;
        }
        return owner.isTeam() && principal.teams().isAdmin(owner.id());
    }

    /** True if the principal may see the owner's values: whoever may manage them, and a team's members. */
    public boolean canReadValues(Principal principal, OrganizationUser owner) {
        return canManageValues(principal, owner) || (owner.isTeam() && principal.teams().isMember(owner.id()));
    }

    /** True if the principal may revoke the owner's credentials: the owner, any admin, and a team's admins. */
    public boolean canRevoke(Principal principal, OrganizationUser owner) {
        return principal.admin() || owner.id().equals(principal.user().id())
                || (owner.isTeam() && principal.teams().isAdmin(owner.id()));
    }
}
