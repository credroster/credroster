package dev.credroster.org;

import dev.credroster.common.CredrosterException;

/**
 * The authenticated person making a request, within their organization: whether they are a global admin, and which
 * teams they are in and a team admin of.
 */
public record Principal(Organization org, OrganizationUser user, boolean admin, TeamRoles teams) {

    public Principal {
        teams = teams == null ? TeamRoles.NONE : teams;
    }

    /** A principal in no team: identities' actors, system actors, admin API keys, and tests. */
    public Principal(Organization org, OrganizationUser user, boolean admin) {
        this(org, user, admin, TeamRoles.NONE);
    }

    public void requireAdmin() {
        if (!admin) {
            throw CredrosterException.forbidden("organization admin required");
        }
    }
}
