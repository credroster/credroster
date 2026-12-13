package dev.credroster.scim;

import dev.credroster.audit.AuditAction;
import dev.credroster.audit.AuditEvent;
import dev.credroster.audit.AuditService;
import dev.credroster.org.Organization;
import dev.credroster.org.OrganizationService;
import dev.credroster.org.OrganizationUser;
import dev.credroster.org.Principal;
import io.micronaut.transaction.annotation.Transactional;
import jakarta.inject.Singleton;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;

/**
 * The bearer token an identity provider uses to provision people over SCIM. One per organization; generating a new one
 * replaces the old. Only a SHA-256 hash is stored, so the value is shown once.
 */
@Singleton
public class ScimTokenService {

    /** The name the identity provider's actions are audited under. */
    public static final String ACTOR_NAME = "Identity provider (SCIM)";
    private static final String PREFIX = "scim_";
    private static final SecureRandom RANDOM = new SecureRandom();

    private final ScimTokenRepository tokens;
    private final OrganizationService organizations;
    private final AuditService audit;
    private final Clock clock;

    public ScimTokenService(ScimTokenRepository tokens, OrganizationService organizations, AuditService audit,
                            Clock clock) {
        this.tokens = tokens;
        this.organizations = organizations;
        this.audit = audit;
        this.clock = clock;
    }

    /** The current token's creation, if there is one. */
    public Optional<ScimToken> current(Principal admin) {
        admin.requireAdmin();
        return tokens.findById(admin.org().id());
    }

    /** Generates a token, replacing any earlier one, and returns its value. */
    @Transactional
    public String generate(Principal admin) {
        admin.requireAdmin();
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String value = PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        ScimToken token = new ScimToken(admin.org().id(), hash(value), clock.instant(), admin.user().id());
        if (tokens.existsById(admin.org().id())) {
            tokens.update(token);
        } else {
            tokens.save(token);
        }
        audit.record(AuditEvent.of(admin.org().id(), AuditAction.SCIM_TOKEN_GENERATED).actor(admin.user().id())
                .target("organization", admin.org().id()));
        return value;
    }

    @Transactional
    public void revoke(Principal admin) {
        admin.requireAdmin();
        if (tokens.existsById(admin.org().id())) {
            tokens.deleteById(admin.org().id());
            audit.record(AuditEvent.of(admin.org().id(), AuditAction.SCIM_TOKEN_REVOKED).actor(admin.user().id())
                    .target("organization", admin.org().id()));
        }
    }

    /**
     * The organization a presented token belongs to, acting as the identity provider: an admin principal on the
     * organization's own "Identity provider (SCIM)" account.
     */
    public Optional<Principal> authenticate(String presented) {
        if (presented == null || !presented.startsWith(PREFIX)) {
            return Optional.empty();
        }
        return tokens.findByTokenHash(hash(presented)).map(token -> {
            Organization org = organizations.get(token.organizationId());
            OrganizationUser actor = organizations.systemActor(org.id(), ACTOR_NAME);
            return new Principal(org, actor, true);
        });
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
