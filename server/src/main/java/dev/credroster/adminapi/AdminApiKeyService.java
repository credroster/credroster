package dev.credroster.adminapi;

import dev.credroster.audit.AuditAction;
import dev.credroster.audit.AuditEvent;
import dev.credroster.audit.AuditService;
import dev.credroster.common.CredrosterException;
import dev.credroster.org.Organization;
import dev.credroster.org.OrganizationService;
import dev.credroster.org.OrganizationUser;
import dev.credroster.org.Principal;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.transaction.annotation.Transactional;
import jakarta.inject.Singleton;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Admin API keys let automation (Terraform, CI, scripts) call the versioned admin API without a browser session. A key
 * is created by an organization admin, belongs to one organization, and is stored only as a SHA-256 hash, so the value
 * is shown once. The format is Credroster's own opaque {@code cat_} value.
 *
 * <p>A key acts as its own <b>service actor</b> — a deactivated synthetic user named "API key: &lt;name&gt;" — so changes
 * made with it are audited under a clear, per-key name. There is a single full-admin scope for now (see the plan's open
 * questions); the key's principal is an organization admin, and the versioned API's narrow surface is what limits what a
 * key can reach. <b>Key creation and revocation are browser-session admin actions</b> (see {@code AdminApiController}),
 * never reachable with a key, so a leaked key cannot mint more.
 */
@Singleton
public class AdminApiKeyService {

    /** Prefix of the synthetic actor a key acts as. The key's name is appended. */
    public static final String ACTOR_PREFIX = "API key: ";
    /** Full admin of the versioned surface. */
    public static final String SCOPE_ADMIN = "admin";
    /** Reading the audit log and the evidence reports only: for a SIEM or compliance tool that pulls. */
    public static final String SCOPE_AUDIT_READ = "audit:read";
    /** The role of a full admin key; the versioned controllers that change things are {@code @Secured} on it. */
    public static final String ROLE = "ADMIN_API";
    /** The role that may read the audit log through the versioned API; both scopes have it. */
    public static final String ROLE_AUDIT_READ = "AUDIT_READ";

    /** The roles a key's scope grants. An unknown scope grants nothing. */
    public static List<String> roles(String scope) {
        return switch (scope) {
            case SCOPE_ADMIN -> List.of(ROLE, ROLE_AUDIT_READ);
            case SCOPE_AUDIT_READ -> List.of(ROLE_AUDIT_READ);
            default -> List.of();
        };
    }

    private static final String PREFIX = "cat_";
    private static final SecureRandom RANDOM = new SecureRandom();

    private final AdminApiKeyRepository keys;
    private final OrganizationService organizations;
    private final AuditService audit;
    private final Clock clock;

    public AdminApiKeyService(AdminApiKeyRepository keys, OrganizationService organizations, AuditService audit,
                              Clock clock) {
        this.keys = keys;
        this.organizations = organizations;
        this.audit = audit;
        this.clock = clock;
    }

    /** A freshly created key. {@code value} is the only time the plaintext exists. */
    public record Created(AdminApiKey key, String value) {
    }

    /** A key that has been presented and found valid, with the admin principal it acts as. */
    public record Authenticated(AdminApiKey key, Principal principal) {
    }

    /** Whether a bearer value has the shape of an admin API key (it may still be unknown, revoked or expired). */
    public static boolean looksLikeKey(String presented) {
        return presented != null && presented.startsWith(PREFIX);
    }

    /** Creates a key for the admin's organization and returns its value once. An expiry is required and must be future. */
    @Transactional
    public Created create(Principal admin, String name, @Nullable Instant expiresAt) {
        return create(admin, name, expiresAt, SCOPE_ADMIN);
    }

    /** As {@link #create(Principal, String, Instant)}, with a scope: {@code admin} or {@code audit:read}. */
    @Transactional
    public Created create(Principal admin, String name, @Nullable Instant expiresAt, @Nullable String scope) {
        admin.requireAdmin();
        String chosen = scope == null || scope.isBlank() ? SCOPE_ADMIN : scope.trim();
        if (roles(chosen).isEmpty()) {
            throw CredrosterException.invalid("the scope must be " + SCOPE_ADMIN + " or " + SCOPE_AUDIT_READ);
        }
        if (name == null || name.isBlank()) {
            throw CredrosterException.invalid("a name is required");
        }
        Instant now = clock.instant();
        if (expiresAt == null) {
            throw CredrosterException.invalid("an expiry is required");
        }
        if (!expiresAt.isAfter(now)) {
            throw CredrosterException.invalid("expiry must be in the future");
        }
        String trimmed = name.trim();
        // Create the service actor now, so the key is attributable from its very first use.
        organizations.systemActor(admin.org().id(), ACTOR_PREFIX + trimmed);
        String value = PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(randomBytes());
        AdminApiKey key = keys.save(new AdminApiKey(UUID.randomUUID(), admin.org().id(), trimmed, hash(value),
                chosen, admin.user().id(), now, expiresAt, null, false));
        audit.record(AuditEvent.of(admin.org().id(), AuditAction.API_KEY_CREATED).actor(admin.user().id())
                .target("admin_api_key", key.id()).with("name", key.name()).with("scope", key.scope())
                .with("expiry", key.expiresAt().toString()).detail(key.name()));
        return new Created(key, value);
    }

    public List<AdminApiKey> list(Principal admin) {
        admin.requireAdmin();
        return keys.findByOrganizationIdOrderByCreatedAtDesc(admin.org().id());
    }

    @Transactional
    public void revoke(Principal admin, UUID id) {
        admin.requireAdmin();
        AdminApiKey key = keys.findByIdAndOrganizationId(id, admin.org().id())
                .orElseThrow(() -> CredrosterException.notFound("admin API key"));
        if (!key.revoked()) {
            keys.update(key.asRevoked());
            audit.record(AuditEvent.of(admin.org().id(), AuditAction.API_KEY_REVOKED).actor(admin.user().id())
                    .target("admin_api_key", key.id()).with("name", key.name()).detail(key.name()));
        }
    }

    /**
     * The organization and service actor a presented key authenticates as. Empty if the value is not a key, or the key
     * is unknown, revoked or expired. Records the key's last-used time.
     */
    @Transactional
    public Optional<Authenticated> authenticate(String presented) {
        if (!looksLikeKey(presented)) {
            return Optional.empty();
        }
        Instant now = clock.instant();
        return keys.findByTokenHash(hash(presented))
                .filter(k -> k.isUsable(now))
                .map(k -> {
                    AdminApiKey used = keys.update(k.usedAt(now));
                    Organization org = organizations.get(used.organizationId());
                    OrganizationUser actor = organizations.systemActor(org.id(), ACTOR_PREFIX + used.name());
                    return new Authenticated(used, new Principal(org, actor, true));
                });
    }

    private static byte[] randomBytes() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return bytes;
    }

    static String hash(String value) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
