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
     * The user a request acts for: the principal themselves, or, for organization admins, an identity.
     * Credroster gives admins no way to read a person's values: they can act as identities, never as people. This covers
     * Credroster's own roles only; whoever operates the secret store or runs Credroster can read values outside it (see
     * "Who can read values" in docs/guide/concepts.md, which also names the known gap through source settings).
     */
    public OrganizationUser subject(Principal principal, @Nullable UUID subjectId) {
        if (subjectId == null || subjectId.equals(principal.user().id())) {
            return principal.user();
        }
        principal.requireAdmin();
        OrganizationUser subject = users.findByIdAndOrganizationId(subjectId, principal.org().id())
                .orElseThrow(() -> CredrosterException.notFound("user"));
        if (!subject.isIdentity()) {
            throw CredrosterException.forbidden("admins can only act as identities");
        }
        return subject;
    }

    /** True if the principal may read and set values for the credential owner: the owner, or an admin for an identity. */
    public boolean canManageValues(Principal principal, OrganizationUser owner) {
        return owner.id().equals(principal.user().id()) || (principal.admin() && owner.isIdentity());
    }
}
