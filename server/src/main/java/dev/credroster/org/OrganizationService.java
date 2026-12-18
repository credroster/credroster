package dev.credroster.org;

import dev.credroster.audit.AuditAction;
import dev.credroster.audit.AuditEvent;
import dev.credroster.audit.AuditService;
import dev.credroster.common.CredrosterException;
import dev.credroster.secretstore.SecretStoreRegistry;
import dev.credroster.session.JdbcSessionStore;
import io.micronaut.context.event.ApplicationEventPublisher;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.transaction.annotation.Transactional;
import jakarta.inject.Singleton;

import java.time.Clock;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;

@Singleton
public class OrganizationService {

    private static final Pattern CODE = Pattern.compile("[a-z0-9]([a-z0-9-]{0,38}[a-z0-9])?");
    public static final String DEFAULT_SECRET_STORE = SecretStoreRegistry.PLATFORM_TYPE;

    private final OrganizationRepository organizations;
    private final OrganizationUserRepository users;
    private final AuditService audit;
    private final JdbcSessionStore browserSessions;
    private final Clock clock;
    private final ApplicationEventPublisher<UserDeactivated> deactivations;

    public OrganizationService(OrganizationRepository organizations, OrganizationUserRepository users,
                               AuditService audit, JdbcSessionStore browserSessions, Clock clock,
                               ApplicationEventPublisher<UserDeactivated> deactivations) {
        this.deactivations = deactivations;
        this.organizations = organizations;
        this.users = users;
        this.audit = audit;
        this.browserSessions = browserSessions;
        this.clock = clock;
    }

    /** Creates an organization: the default one on first start (see {@link DefaultOrganization}). */
    @Transactional
    public Organization create(String name, String code, @Nullable String domain, @Nullable String adminRoleName) {
        String normalized = code == null ? "" : code.trim().toLowerCase(Locale.ROOT);
        if (!CODE.matcher(normalized).matches()) {
            throw CredrosterException.invalid("code must be 1-40 characters: lowercase letters, digits and dashes");
        }
        if (name == null || name.isBlank()) {
            throw CredrosterException.invalid("name is required");
        }
        if (organizations.findByCode(normalized).isPresent()) {
            throw CredrosterException.conflict("organization code already exists");
        }
        String role = adminRoleName == null || adminRoleName.isBlank() ? null : adminRoleName.trim();
        Organization org = organizations.save(Organization.create(UUID.randomUUID(), name.trim(), normalized,
                domain == null || domain.isBlank() ? null : domain.trim(), role, DEFAULT_SECRET_STORE,
                clock.instant()));
        audit.record(AuditEvent.of(org.id(), AuditAction.ORGANIZATION_CREATED).target("organization", org.id())
                .with("code", org.code()).detail(org.code()));
        return org;
    }

    /** Admin action: let a person into the organization before they have signed in. */
    @Transactional
    public OrganizationUser addPerson(Principal admin, String email, @Nullable String name, boolean makeAdmin) {
        admin.requireAdmin();
        if (!Identity.isEmail(email)) {
            throw CredrosterException.invalid("a valid email address is required");
        }
        String normalized = Identity.normalize(email);
        if (users.findByOrganizationIdAndEmail(admin.org().id(), normalized).isPresent()) {
            throw CredrosterException.conflict("that person is already in the organization");
        }
        OrganizationUser user = users.save(new OrganizationUser(UUID.randomUUID(), admin.org().id(),
                name == null || name.isBlank() ? normalized : name.trim(), normalized, UserType.PERSON,
                UserStatus.ACTIVE, makeAdmin, clock.instant()));
        audit.record(AuditEvent.of(admin.org().id(), AuditAction.PERSON_ADDED).actor(admin.user().id())
                .subject(user.id()).target("user", user.id()).with("email", normalized).with("admin", makeAdmin)
                .detail(normalized + (makeAdmin ? " (admin)" : "")));
        return user;
    }

    @Transactional
    public OrganizationUser setAdmin(Principal admin, UUID userId, boolean makeAdmin) {
        admin.requireAdmin();
        OrganizationUser user = user(admin.org().id(), userId);
        if (!user.isPerson()) {
            throw CredrosterException.invalid("only people can be admins");
        }
        OrganizationUser updated = users.update(user.withAdmin(makeAdmin));
        audit.record(AuditEvent.of(admin.org().id(), AuditAction.USER_ADMIN_CHANGED).actor(admin.user().id())
                .subject(user.id()).target("user", user.id()).with("admin", makeAdmin)
                .detail(String.valueOf(makeAdmin)));
        return updated;
    }

    /** Admin action: make a person an admin by email, adding them to the organization if they are not in it yet. */
    @Transactional
    public OrganizationUser grantAdmin(Principal admin, String email) {
        admin.requireAdmin();
        if (!Identity.isEmail(email)) {
            throw CredrosterException.invalid("a valid email address is required");
        }
        String normalized = Identity.normalize(email);
        java.util.Optional<OrganizationUser> existing = users.findByOrganizationIdAndEmail(admin.org().id(), normalized);
        if (existing.isEmpty()) {
            return addPerson(admin, normalized, null, true);
        }
        if (!existing.get().isActive()) {
            throw CredrosterException.invalid("that person is deactivated; reactivate them on the Users page first");
        }
        return existing.get().admin() ? existing.get() : setAdmin(admin, existing.get().id(), true);
    }

    /** Admin action: take away someone's admin flag. Admins cannot remove themselves, so nobody locks themselves out. */
    @Transactional
    public OrganizationUser revokeAdmin(Principal admin, UUID userId) {
        admin.requireAdmin();
        if (admin.user().id().equals(userId)) {
            throw CredrosterException.invalid("You cannot remove yourself as an admin. Ask another admin to do it.");
        }
        return setAdmin(admin, userId, false);
    }

    public Organization get(UUID id) {
        return organizations.findById(id).orElseThrow(() -> CredrosterException.notFound("organization"));
    }

    public java.util.Optional<Organization> findByCode(String code) {
        return organizations.findByCode(code.toLowerCase(Locale.ROOT));
    }

    /** Just-in-time provisioning of a person on login. Deactivated users keep their status. */
    @Transactional
    public OrganizationUser findOrProvisionPerson(Organization org, String email, String name) {
        String normalized = email.toLowerCase(Locale.ROOT);
        return users.findByOrganizationIdAndEmail(org.id(), normalized).orElseGet(() -> {
            OrganizationUser user = users.save(new OrganizationUser(UUID.randomUUID(), org.id(),
                    name == null || name.isBlank() ? normalized : name, normalized, UserType.PERSON,
                    UserStatus.ACTIVE, false, clock.instant()));
            audit.record(AuditEvent.of(org.id(), AuditAction.USER_PROVISIONED).actor(user.id()).subject(user.id())
                    .target("user", user.id()).with("email", normalized).detail(normalized));
            return user;
        });
    }

    @Transactional
    public OrganizationUser createIdentity(Principal admin, String name) {
        return createIdentity(admin, name, null);
    }

    /**
     * Creates an identity. The caller may supply its {@code id} so it can build things that embed it (such as a trust
     * policy's per-identity audience) before the identity exists; a null id is generated. The id must be free.
     */
    @Transactional
    public OrganizationUser createIdentity(Principal admin, String name, @Nullable UUID id) {
        admin.requireAdmin();
        if (name == null || name.isBlank()) {
            throw CredrosterException.invalid("name is required");
        }
        if (id != null && users.findById(id).isPresent()) {
            throw CredrosterException.invalid("that identity id is already in use");
        }
        OrganizationUser user = users.save(new OrganizationUser(id == null ? UUID.randomUUID() : id, admin.org().id(),
                name.trim(), null, UserType.IDENTITY, UserStatus.ACTIVE, false, clock.instant()));
        audit.record(AuditEvent.of(admin.org().id(), AuditAction.IDENTITY_CREATED).actor(admin.user().id())
                .subject(user.id()).target("user", user.id()).with("name", user.name()).detail(user.name()));
        return user;
    }

    /** Admin action (or the identity provider through SCIM): a person's display name changed. */
    @Transactional
    public OrganizationUser rename(Principal admin, UUID userId, String name) {
        admin.requireAdmin();
        OrganizationUser user = user(admin.org().id(), userId);
        if (name == null || name.isBlank() || name.trim().equals(user.name())) {
            return user;
        }
        OrganizationUser updated = users.update(user.withName(name.trim()));
        audit.record(AuditEvent.of(admin.org().id(), AuditAction.USER_RENAMED).actor(admin.user().id())
                .subject(user.id()).target("user", user.id()).with("name", name.trim()).detail(name.trim()));
        return updated;
    }

    /**
     * The organization's own account for an automated actor (for example the identity provider through SCIM), so its
     * actions are audited under a clear name. Created on first use as a deactivated system user: it never signs in
     * and holds no credentials.
     */
    @Transactional
    public OrganizationUser systemActor(UUID organizationId, String name) {
        // Two first calls at once would both find nothing and both create one. Taking a lock per organization and
        // name makes the second wait, and then find the first's user.
        users.lock("system-actor|" + organizationId + "|" + name);
        return users.findByOrganizationIdAndTypeAndName(organizationId, UserType.SYSTEM, name).stream()
                .filter(u -> !u.isActive()).findFirst()
                .orElseGet(() -> users.save(new OrganizationUser(UUID.randomUUID(), organizationId, name, null,
                        UserType.SYSTEM, UserStatus.DEACTIVATED, false, clock.instant())));
    }

    @Transactional
    public OrganizationUser setStatus(Principal admin, UUID userId, UserStatus status) {
        admin.requireAdmin();
        OrganizationUser user = user(admin.org().id(), userId);
        OrganizationUser updated = users.update(user.withStatus(status));
        audit.record(AuditEvent.of(admin.org().id(), AuditAction.USER_STATUS_CHANGED).actor(admin.user().id())
                .subject(user.id()).target("user", user.id()).with("status", status).detail(status.name()));
        if (status == UserStatus.DEACTIVATED && user.type() == UserType.PERSON && user.email() != null) {
            // Their browser sessions end now, not when they next expire. Every path that deactivates someone (admin
            // pages, the admin API, SCIM, offboarding) comes through here.
            browserSessions.revokeAll(user.email());
        }
        if (status == UserStatus.DEACTIVATED && user.isActive()) {
            deactivations.publishEvent(new UserDeactivated(admin.org().id(), user.id(), admin.user().id()));
        }
        return updated;
    }

    public java.util.Optional<OrganizationUser> findPerson(UUID organizationId, UUID userId) {
        return users.findByIdAndOrganizationId(userId, organizationId).filter(u -> u.type() == UserType.PERSON);
    }

    public java.util.Optional<OrganizationUser> findPersonByEmail(UUID organizationId, String email) {
        return users.findByOrganizationIdAndEmail(organizationId, email).filter(u -> u.type() == UserType.PERSON);
    }

    public OrganizationUser user(UUID organizationId, UUID userId) {
        return users.findByIdAndOrganizationId(userId, organizationId)
                .orElseThrow(() -> CredrosterException.notFound("user"));
    }

    public List<OrganizationUser> identities(UUID organizationId) {
        return users.findByOrganizationIdAndTypeOrderByName(organizationId, UserType.IDENTITY);
    }

    public List<OrganizationUser> allUsers(UUID organizationId) {
        return users.findByOrganizationIdOrderByName(organizationId);
    }
}
