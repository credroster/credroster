package dev.credroster.org;

import dev.credroster.common.CredrosterException;
import io.micronaut.context.annotation.Value;
import io.micronaut.context.event.ApplicationEventListener;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.runtime.server.event.ServerStartupEvent;
import jakarta.inject.Singleton;

import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * The organization every request belongs to unless it names another one. It is created on first start from
 * {@code credroster.default-org} (name, email domain); after that its admins edit those on the Settings page, and the
 * configuration is not applied again.
 *
 * <p>Who may enter: anyone who signs in, or only people whose email is on the organization's domain when one is set.
 *
 * <p>Admins are people in an admin group, people flagged admin, and bootstrap admins. Configured admin groups
 * ({@code credroster.default-org.admin-groups}) and bootstrap admin emails ({@code credroster.default-org.admins}) are
 * never copied into the database: they count on every request, next to the groups stored on the Settings page. So the
 * first person to sign in from a configured group is an admin, a restart never undoes a Settings change, and whoever
 * runs the server can always restore admin access through configuration.
 */
@Singleton
public class DefaultOrganization implements ApplicationEventListener<ServerStartupEvent> {

    private final OrganizationRepository organizations;
    private final OrganizationService organizationService;
    private final String code;
    private final String name;
    @Nullable private final String domain;
    private final Set<String> configuredAdminGroups;
    private final Set<String> bootstrapAdmins;
    private final boolean openSignup;

    public DefaultOrganization(OrganizationRepository organizations, OrganizationService organizationService,
                               @Value("${credroster.default-org.code:default}") String code,
                               @Value("${credroster.default-org.name:Credroster}") String name,
                               @Value("${credroster.default-org.domain:}") String domain,
                               @Value("${credroster.default-org.admin-groups:}") List<String> adminGroups,
                               @Value("${credroster.default-org.admins:}") List<String> admins,
                               @Value("${credroster.default-org.open-signup:false}") boolean openSignup) {
        this.organizations = organizations;
        this.organizationService = organizationService;
        this.code = code.trim().toLowerCase(Locale.ROOT);
        this.name = name.trim();
        this.domain = domain == null || domain.isBlank() ? null : domain.trim().toLowerCase(Locale.ROOT);
        this.configuredAdminGroups = Set.copyOf(Organization.parseGroups(String.join(",", adminGroups)));
        this.openSignup = openSignup;
        this.bootstrapAdmins = admins.stream().filter(Objects::nonNull).map(String::trim).filter(s -> !s.isEmpty())
                .map(Identity::normalize).collect(Collectors.toCollection(TreeSet::new));
    }

    @Override
    public void onApplicationEvent(ServerStartupEvent event) {
        get();
    }

    /** The default organization, created from configuration if it does not exist yet. */
    public Organization get() {
        return organizations.findByCode(code).orElseGet(this::create);
    }

    public boolean isDefault(Organization org) {
        return org.code().equals(code);
    }

    /**
     * Whether someone with this email joins on signing in. Existing members are decided by their status instead. With a
     * domain, people on it join. Without one, nobody joins by signing in unless open sign-up is configured: an identity
     * provider that lets anyone sign in (Google, Entra ID's common endpoint) must not make anyone a member.
     */
    public boolean admits(Organization org, String email) {
        if (!isDefault(org)) {
            return false;
        }
        if (org.domain() == null || org.domain().isBlank()) {
            return openSignup;
        }
        return MembershipService.domainMatches(org, email);
    }

    /** Whether this email is a bootstrap admin from configuration. */
    public boolean isConfiguredAdmin(Organization org, @Nullable String email) {
        return isDefault(org) && email != null && bootstrapAdmins.contains(Identity.normalize(email));
    }

    /** The admin groups from configuration, which count for the default organization whatever Settings holds. */
    public Set<String> configuredAdminGroups(Organization org) {
        return isDefault(org) ? new TreeSet<>(configuredAdminGroups) : Set.of();
    }

    /** The bootstrap admins from configuration, sorted. */
    public Set<String> bootstrapAdmins() {
        return bootstrapAdmins;
    }

    private synchronized Organization create() {
        return organizations.findByCode(code).orElseGet(() -> {
            try {
                // Admin groups are not stored: the configured ones always count (see configuredAdminGroups).
                return organizationService.create(name, code, domain, null);
            } catch (CredrosterException e) {
                // Another instance created it first.
                return organizations.findByCode(code).orElseThrow(() -> e);
            }
        });
    }
}
