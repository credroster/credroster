package dev.credroster.auth;

import dev.credroster.org.DefaultOrganization;
import dev.credroster.org.Organization;
import io.micronaut.http.HttpRequest;
import jakarta.inject.Singleton;

/**
 * Finds the organization a request is for: always the default organization ({@link DefaultOrganization}). The data
 * model is per organization, so every service still takes the organization this returns.
 *
 * <p>Tests replace this bean to give each test class an organization of its own.
 */
@Singleton
public class OrganizationResolver {

    private final DefaultOrganization defaultOrganization;

    public OrganizationResolver(DefaultOrganization defaultOrganization) {
        this.defaultOrganization = defaultOrganization;
    }

    /** The organization for this request. */
    public Organization resolve(HttpRequest<?> request) {
        return defaultOrganization.get();
    }
}
