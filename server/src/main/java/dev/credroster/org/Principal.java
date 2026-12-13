package dev.credroster.org;

import dev.credroster.common.CredrosterException;

/** The authenticated person making a request, within their organization. */
public record Principal(Organization org, OrganizationUser user, boolean admin) {

    public void requireAdmin() {
        if (!admin) {
            throw CredrosterException.forbidden("organization admin required");
        }
    }
}
