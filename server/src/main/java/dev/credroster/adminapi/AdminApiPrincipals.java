package dev.credroster.adminapi;

import dev.credroster.org.Organization;
import dev.credroster.org.OrganizationService;
import dev.credroster.org.OrganizationUser;
import dev.credroster.org.Principal;
import io.micronaut.security.authentication.Authentication;
import jakarta.inject.Singleton;

import java.util.Map;
import java.util.UUID;

/**
 * Rebuilds the domain {@link Principal} for a versioned admin API request from the {@link Authentication} that
 * {@link AdminApiKeyAuthenticationFetcher} put on it. The key's organization and service actor are carried as id
 * attributes, so the versioned controllers can call the existing services (which take a {@code Principal} and call
 * {@code requireAdmin()}) unchanged — the same way the browser API resolves a person through {@code ApiSupport}.
 */
@Singleton
public class AdminApiPrincipals {

    private final OrganizationService organizations;

    public AdminApiPrincipals(OrganizationService organizations) {
        this.organizations = organizations;
    }

    public Principal resolve(Authentication authentication) {
        Map<String, Object> attributes = authentication.getAttributes();
        UUID orgId = UUID.fromString(String.valueOf(attributes.get("orgId")));
        UUID actorId = UUID.fromString(String.valueOf(attributes.get("actorId")));
        Organization org = organizations.get(orgId);
        OrganizationUser actor = organizations.user(org.id(), actorId);
        return new Principal(org, actor, true);
    }
}
