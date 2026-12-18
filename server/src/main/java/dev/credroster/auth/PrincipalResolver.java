package dev.credroster.auth;

import dev.credroster.org.DefaultOrganization;
import dev.credroster.org.Identities;
import dev.credroster.org.Identity;
import dev.credroster.org.MembershipService;
import dev.credroster.org.Organization;
import dev.credroster.org.OrganizationUser;
import dev.credroster.org.Principal;
import dev.credroster.org.TeamRoles;
import dev.credroster.team.TeamMembership;
import io.micronaut.http.HttpRequest;
import io.micronaut.security.authentication.Authentication;
import jakarta.inject.Singleton;

import java.util.Set;

/**
 * Turns an authenticated session into a {@link Principal} for the organization the request is for. Signing in does
 * not grant entry: the person must be a member, or match the organization's domain (see {@link MembershipService}).
 */
@Singleton
public class PrincipalResolver {

    private final OrganizationResolver organizations;
    private final MembershipService membership;
    private final DefaultOrganization defaultOrganization;
    private final Identities identities;
    private final TeamMembership teams;

    public PrincipalResolver(OrganizationResolver organizations, MembershipService membership,
                             DefaultOrganization defaultOrganization, Identities identities, TeamMembership teams) {
        this.teams = teams;
        this.organizations = organizations;
        this.membership = membership;
        this.defaultOrganization = defaultOrganization;
        this.identities = identities;
    }

    public Principal resolve(HttpRequest<?> request, Authentication authentication) {
        Organization org = organizations.resolve(request);
        Identity identity = identities.require(authentication);
        boolean adminByConfiguration = defaultOrganization.isConfiguredAdmin(org, identity.email())
                || inAny(defaultOrganization.configuredAdminGroups(org), authentication)
                || inAny(org.adminGroups(), authentication);
        OrganizationUser user = membership.enter(org, identity, adminByConfiguration);
        // Teams are what the identity provider says for this session (or, for a team that follows a SCIM group, what
        // SCIM says now).
        TeamRoles roles = teams.signedIn(org, user, authentication);
        return new Principal(org, user, isAdmin(org, user, authentication) || adminByConfiguration, roles);
    }

    private static boolean inAny(Set<String> groups, Authentication authentication) {
        if (groups.isEmpty()) {
            return false;
        }
        Set<String> held = Identity.groups(authentication);
        return groups.stream().anyMatch(g -> held.contains(g) || held.contains(Identity.topLevelName(g)));
    }

    /**
     * An admin is flagged in Credroster, or is in one of the organization's admin groups at the identity provider
     * ({@link Identity#groups}). For the default organization, the admin groups and bootstrap admins from configuration
     * count too.
     */
    static boolean isAdmin(Organization org, OrganizationUser user, Authentication authentication) {
        if (user.admin()) {
            return true;
        }
        return inAny(org.adminGroups(), authentication);
    }
}
