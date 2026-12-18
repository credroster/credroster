package dev.credroster.exchange;

import dev.credroster.audit.AuditAction;
import dev.credroster.audit.AuditEvent;
import dev.credroster.audit.AuditService;
import dev.credroster.common.CredrosterException;
import dev.credroster.org.AccessService;
import dev.credroster.org.Organization;
import dev.credroster.org.OrganizationRepository;
import dev.credroster.org.OrganizationUser;
import dev.credroster.org.OrganizationUserRepository;
import dev.credroster.org.Principal;
import dev.credroster.spec.CredentialSpecService;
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
import java.util.Set;
import java.util.UUID;

/**
 * Exchange tokens let an application read a user's credentials for a listed set of specs until the token expires.
 * The format is Credroster's own: an opaque random value, stored only as a hash.
 */
@Singleton
public class ExchangeTokenService {

    private static final String PREFIX = "cst_";

    /** Whether a bearer value has the shape of an exchange token (it may still be unknown, revoked or expired). */
    public static boolean looksLikeToken(String presented) {
        return presented != null && presented.startsWith(PREFIX);
    }
    private static final SecureRandom RANDOM = new SecureRandom();

    private final ExchangeTokenRepository tokens;
    private final ExchangeTokenSpecRepository tokenSpecs;
    private final CredentialSpecService specs;
    private final OrganizationRepository organizations;
    private final OrganizationUserRepository users;
    private final AccessService access;
    private final AuditService audit;
    private final Clock clock;

    public ExchangeTokenService(ExchangeTokenRepository tokens, ExchangeTokenSpecRepository tokenSpecs,
                                CredentialSpecService specs, OrganizationRepository organizations,
                                OrganizationUserRepository users, AccessService access, AuditService audit,
                                Clock clock) {
        this.tokens = tokens;
        this.tokenSpecs = tokenSpecs;
        this.specs = specs;
        this.organizations = organizations;
        this.users = users;
        this.access = access;
        this.audit = audit;
        this.clock = clock;
    }

    /** A freshly created token. {@code value} is the only time the plaintext exists. */
    public record Created(ExchangeToken token, String value) {
    }

    /** A token that has been presented and found valid. */
    public record Authenticated(ExchangeToken token, Organization organization, OrganizationUser user,
                                Set<UUID> specIds) {
    }

    @Transactional
    public Created create(Principal principal, UUID subjectId, String application, Set<UUID> specIds,
                          Instant expiry) {
        OrganizationUser subject = access.subject(principal, subjectId);
        if (subject.isTeam()) {
            throw CredrosterException.invalid("a team has no exchange tokens: give the application an identity instead");
        }
        if (!subject.isActive()) {
            throw CredrosterException.forbidden("user is deactivated");
        }
        if (application == null || application.isBlank()) {
            throw CredrosterException.invalid("application is required");
        }
        if (specIds == null || specIds.isEmpty()) {
            throw CredrosterException.invalid("choose at least one credential spec");
        }
        Instant now = clock.instant();
        Organization org = principal.org();
        if (!expiry.isAfter(now)) {
            throw CredrosterException.invalid("expiry must be in the future");
        }
        // The maximum is read from the organization at creation time; existing tokens keep their own expiry.
        if (expiry.isAfter(now.plus(org.exchangeTokenMaxExpiry()))) {
            throw CredrosterException.invalid("expiry exceeds the organization's maximum of "
                    + org.exchangeTokenMaxExpiry());
        }
        for (UUID specId : specIds) {
            specs.getActive(org.id(), specId);
        }

        String value = PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(randomBytes());
        ExchangeToken token = tokens.save(new ExchangeToken(UUID.randomUUID(), org.id(), subject.id(),
                principal.user().id(), application.trim(), hash(value), expiry, TokenStatus.ACTIVE, now, null));
        for (UUID specId : specIds) {
            tokenSpecs.save(new ExchangeTokenSpec(UUID.randomUUID(), token.id(), specId));
        }
        audit.record(AuditEvent.of(org.id(), AuditAction.EXCHANGE_TOKEN_CREATED).actor(principal.user().id())
                .subject(subject.id()).target("exchange_token", token.id()).with("application", token.application())
                .with("expiry", String.valueOf(expiry)).detail(token.application() + " until " + expiry));
        return new Created(token, value);
    }

    public List<ExchangeToken> list(Principal principal, UUID subjectId) {
        OrganizationUser subject = access.subject(principal, subjectId);
        return tokens.findByOrganizationIdAndUserIdOrderByCreatedAtDesc(principal.org().id(), subject.id());
    }

    public Set<UUID> specIds(UUID tokenId) {
        return tokenSpecs.findByExchangeTokenId(tokenId).stream().map(ExchangeTokenSpec::specId)
                .collect(java.util.stream.Collectors.toSet());
    }

    /** Owners and organization admins can revoke a token. */
    @Transactional
    public void revoke(Principal principal, UUID tokenId) {
        ExchangeToken token = tokens.findByIdAndOrganizationId(tokenId, principal.org().id())
                .orElseThrow(() -> CredrosterException.notFound("exchange token"));
        if (!principal.admin() && !token.userId().equals(principal.user().id())) {
            throw CredrosterException.notFound("exchange token");
        }
        tokens.update(token.withStatus(TokenStatus.REVOKED));
        audit.record(AuditEvent.of(token.organizationId(), AuditAction.EXCHANGE_TOKEN_REVOKED)
                .actor(principal.user().id()).subject(token.userId()).target("exchange_token", token.id())
                .with("application", token.application()).detail(token.application()));
    }

    /** Looks up a presented token value. Empty if unknown, revoked, expired, or its user is deactivated. */
    public Optional<Authenticated> authenticate(String presented) {
        if (presented == null || !presented.startsWith(PREFIX)) {
            return Optional.empty();
        }
        Instant now = clock.instant();
        return tokens.findByTokenHash(hash(presented))
                .filter(t -> usable(t, now))
                .flatMap(t -> users.findById(t.userId()).filter(OrganizationUser::isActive)
                        .flatMap(u -> organizations.findById(t.organizationId()).map(org -> {
                            ExchangeToken used = tokens.update(t.usedAt(now));
                            return new Authenticated(used, org, u, specIds(t.id()));
                        })));
    }

    /**
     * Whether a known token may still be used. A revoked or expired one is refused and audited: it was real once, so
     * the entry names its owner and application. A value that matches no token is not audited (anyone can send one).
     */
    private boolean usable(ExchangeToken t, Instant now) {
        String reason = t.status() != TokenStatus.ACTIVE ? "the exchange token is " + t.status().name()
                .toLowerCase(java.util.Locale.ROOT) : !t.expiry().isAfter(now) ? "the exchange token has expired" : null;
        if (reason == null) {
            return true;
        }
        audit.record(AuditEvent.of(t.organizationId(), AuditAction.CREDENTIAL_READ_REFUSED).subject(t.userId())
                .token(t.id()).with("application", t.application()).with("via", "token").with("reason", reason)
                .detail(t.application() + ": " + reason));
        return false;
    }

    private static byte[] randomBytes() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return bytes;
    }

    /** The exchange token with this value in the organization, if the value is one (only hashes are stored). */
    public Optional<ExchangeToken> findByValue(UUID organizationId, String value) {
        return tokens.findByTokenHash(hash(value.strip())).filter(t -> t.organizationId().equals(organizationId));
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
