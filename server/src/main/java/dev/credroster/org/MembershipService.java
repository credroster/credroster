package dev.credroster.org;

import dev.credroster.common.CredrosterException;
import jakarta.inject.Singleton;

import java.time.Clock;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

/**
 * Who belongs to which organization, and who may enter one. For the default organization, signing in is enough
 * (restricted to its domain when one is configured; see {@link DefaultOrganization}). For any other organization a
 * person needs an organization user (added by an admin, or created by them when they made the organization), or an
 * email on the organization's configured domain.
 */
@Singleton
public class MembershipService {

    /** Shown for an organization that does not exist and for one the person may not enter, alike. */
    public static final String NO_ACCESS = "You do not have access to this organization. If you expect to, ask an admin to add you.";

    private final OrganizationUserRepository users;
    private final AccountRepository accounts;
    private final OrganizationService organizationService;
    private final DefaultOrganization defaultOrganization;
    private final Clock clock;

    public MembershipService(OrganizationUserRepository users, AccountRepository accounts,
                             OrganizationService organizationService,
                             DefaultOrganization defaultOrganization, Clock clock) {
        this.users = users;
        this.accounts = accounts;
        this.organizationService = organizationService;
        this.defaultOrganization = defaultOrganization;
        this.clock = clock;
    }

    /** Creates the account on first sign-in: this is the sign-up. */
    public Account accountFor(Identity identity) {
        return accounts.findByEmail(identity.email())
                .orElseGet(() -> accounts.save(new Account(UUID.randomUUID(), identity.email(), identity.name(),
                        clock.instant())));
    }

    /** Returns the organization user for a person entering, creating one only for a domain match. */
    /**
     * The member signing in, added on their first sign-in if the organization admits them. {@code vouched} is true for
     * someone configuration already names (a bootstrap admin, or a member of an admin group): they join whatever the
     * domain says.
     */
    public OrganizationUser enter(Organization org, Identity identity, boolean vouched) {
        Optional<OrganizationUser> existing = users.findByOrganizationIdAndEmail(org.id(), identity.email());
        if (existing.isPresent()) {
            if (!existing.get().isActive()) {
                throw CredrosterException.forbidden("this account is deactivated");
            }
            return existing.get();
        }
        if (vouched || joinsOnEntry(org, identity.email())) {
            return organizationService.findOrProvisionPerson(org, identity.email(), identity.name());
        }
        throw CredrosterException.forbidden(NO_ACCESS);
    }

    private boolean joinsOnEntry(Organization org, String email) {
        return defaultOrganization.isDefault(org) ? defaultOrganization.admits(org, email) : domainMatches(org, email);
    }

    static boolean domainMatches(Organization org, String email) {
        String domain = org.domain();
        return domain != null && !domain.isBlank()
                && Identity.normalize(email).endsWith("@" + domain.trim().toLowerCase(Locale.ROOT));
    }
}
