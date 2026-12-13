package dev.credroster.support;

import dev.credroster.auth.OrganizationResolver;
import dev.credroster.common.CredrosterException;
import dev.credroster.org.DefaultOrganization;
import dev.credroster.org.MembershipService;
import dev.credroster.org.Organization;
import dev.credroster.org.OrganizationService;
import io.micronaut.context.annotation.Replaces;
import io.micronaut.http.HttpRequest;
import jakarta.inject.Singleton;

/**
 * Test classpath only: lets a test pick its organization with the {@value #HEADER} header, so each test class works in
 * an organization of its own and tests do not see each other's data. Without the header, the default organization.
 */
@Singleton
@Replaces(OrganizationResolver.class)
public class TestOrganizationResolver extends OrganizationResolver {

    public static final String HEADER = "X-Test-Organization";

    private final OrganizationService organizations;

    public TestOrganizationResolver(DefaultOrganization defaultOrganization, OrganizationService organizations) {
        super(defaultOrganization);
        this.organizations = organizations;
    }

    @Override
    public Organization resolve(HttpRequest<?> request) {
        String code = request.getHeaders().get(HEADER);
        if (code == null || code.isBlank()) {
            return super.resolve(request);
        }
        return organizations.findByCode(code.trim())
                .orElseThrow(() -> CredrosterException.forbidden(MembershipService.NO_ACCESS));
    }
}
