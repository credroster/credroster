package dev.credroster.exchange;

import dev.credroster.audit.AuditAction;
import dev.credroster.audit.AuditEvent;
import dev.credroster.audit.AuditService;
import dev.credroster.common.CredrosterException;
import dev.credroster.org.Organization;
import dev.credroster.org.OrganizationRepository;
import dev.credroster.org.OrganizationUser;
import dev.credroster.org.OrganizationUserRepository;
import dev.credroster.org.Principal;
import dev.credroster.session.JdbcSessionStore;
import io.micronaut.context.annotation.Value;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.core.type.Argument;
import io.micronaut.serde.ObjectMapper;
import io.micronaut.transaction.annotation.Transactional;
import jakarta.inject.Singleton;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Signs the CLI in with the browser. The CLI opens the web app with a PKCE challenge; the person, signed in there,
 * approves it ({@link #authorize}), which gives the browser a one-time code to hand back to the CLI; the CLI swaps the
 * code and its verifier for a session token ({@link #exchange}). The session reads only the person's own credentials,
 * ends at its expiry, and stops at once when it is revoked or the person is deactivated.
 *
 * <p>Like exchange tokens, the code and the session token are opaque random values stored only as hashes.
 */
@Singleton
public class CliSessionService {

    public static final String SESSION_PREFIX = "css_";
    static final String CODE_PREFIX = "csc_";
    /** How long an approved login waits for the CLI to collect it. */
    static final Duration CODE_LIFETIME = Duration.ofMinutes(5);
    /** An S256 PKCE challenge: the base64url SHA-256 of the verifier, without padding. */
    private static final Pattern CHALLENGE = Pattern.compile("[A-Za-z0-9_-]{43}");
    /** A PKCE verifier (RFC 7636): 43 to 128 unreserved characters. */
    private static final Pattern VERIFIER = Pattern.compile("[A-Za-z0-9._~-]{43,128}");
    private static final int MAX_CLIENT = 100;
    private static final SecureRandom RANDOM = new SecureRandom();

    /** Whether a bearer value has the shape of a CLI session token (it may still be unknown, ended or expired). */
    public static boolean looksLikeSession(@Nullable String presented) {
        return presented != null && presented.startsWith(SESSION_PREFIX);
    }

    private final CliLoginRepository logins;
    private final CliSessionRepository sessions;
    private final OrganizationRepository organizations;
    private final OrganizationUserRepository users;
    private final AuditService audit;
    private final Clock clock;
    private final Duration lifetime;
    private final ObjectMapper json;
    private final JdbcSessionStore browserSessions;

    public CliSessionService(CliLoginRepository logins, CliSessionRepository sessions,
                             OrganizationRepository organizations, OrganizationUserRepository users, AuditService audit,
                             Clock clock, @Value("${credroster.cli.session-lifetime:12h}") Duration lifetime,
                             ObjectMapper json, JdbcSessionStore browserSessions) {
        this.json = json;
        this.browserSessions = browserSessions;
        this.logins = logins;
        this.sessions = sessions;
        this.organizations = organizations;
        this.users = users;
        this.audit = audit;
        this.clock = clock;
        this.lifetime = lifetime;
    }

    /** A new session. {@code value} is the only time the plaintext exists. */
    public record Created(CliSession session, Organization organization, OrganizationUser user, String value) {
    }

    /** A session token that has been presented and found valid. */
    public record Authenticated(CliSession session, Organization organization, OrganizationUser user) {
    }

    /** How long a new session in this organization lasts: the configured lifetime, at most the exchange token maximum. */
    public Duration lifetime(Organization org) {
        Duration max = org.exchangeTokenMaxExpiry();
        return lifetime.compareTo(max) > 0 ? max : lifetime;
    }

    /**
     * The signed-in person approves a CLI login. Returns the one-time code the browser hands to the CLI. Always for the
     * person themselves: an admin acting as an identity cannot sign the CLI in as it. The session keeps the team values
     * of the browser session approving it, so it reads the same teams' shared credentials.
     */
    @Transactional
    public String authorize(Principal principal, String challenge, @Nullable String client) {
        if (!principal.user().isActive()) {
            throw CredrosterException.forbidden("user is deactivated");
        }
        if (challenge == null || !CHALLENGE.matcher(challenge).matches()) {
            throw CredrosterException.invalid("the login link is incomplete; run credroster login again");
        }
        String name = client == null || client.isBlank() ? "credroster CLI" : client.strip();
        if (name.length() > MAX_CLIENT) {
            name = name.substring(0, MAX_CLIENT);
        }
        Instant now = clock.instant();
        logins.deleteExpired(now.minus(Duration.ofHours(1)));
        String code = CODE_PREFIX + random();
        logins.save(new CliLogin(UUID.randomUUID(), principal.org().id(), principal.user().id(),
                ExchangeTokenService.hash(code), challenge, name, now.plus(CODE_LIFETIME), now, null,
                write(principal.teams().claims())));
        return code;
    }

    /**
     * The CLI swaps an approved code and its PKCE verifier for a session. A code works once: a second try, a wrong
     * verifier or an expired code is refused, and the code is spent either way.
     */
    @Transactional(noRollbackFor = CredrosterException.class) // a refused try still spends the code
    public Created exchange(String code, String verifier) {
        CredrosterException refused = CredrosterException.invalid(
                "the login code is unknown, expired or already used; run credroster login again");
        if (code == null || !code.startsWith(CODE_PREFIX) || verifier == null
                || !VERIFIER.matcher(verifier).matches()) {
            throw refused;
        }
        Instant now = clock.instant();
        CliLogin login = logins.findByCodeHash(ExchangeTokenService.hash(code.strip())).orElseThrow(() -> refused);
        if (logins.markUsed(login.id(), now) != 1 || !login.expiry().isAfter(now)) {
            throw refused;
        }
        if (!MessageDigest.isEqual(s256(verifier).getBytes(StandardCharsets.US_ASCII),
                login.challenge().getBytes(StandardCharsets.US_ASCII))) {
            throw refused;
        }
        OrganizationUser user = users.findById(login.userId()).filter(OrganizationUser::isActive)
                .orElseThrow(() -> CredrosterException.forbidden("user is deactivated"));
        Organization org = organizations.findById(login.organizationId()).orElseThrow(() -> refused);
        String value = SESSION_PREFIX + random();
        CliSession session = sessions.save(new CliSession(UUID.randomUUID(), org.id(), user.id(), login.client(),
                ExchangeTokenService.hash(value), now.plus(lifetime(org)), TokenStatus.ACTIVE, now, null,
                login.teamClaims()));
        audit.record(AuditEvent.of(org.id(), AuditAction.CLI_SESSION_CREATED).actor(user.id()).subject(user.id())
                .target("cli_session", session.id()).with("client", session.client())
                .with("expiry", String.valueOf(session.expiry()))
                .detail(session.client() + " until " + session.expiry()));
        return new Created(session, org, user, value);
    }

    /** Looks up a presented session token. Empty if unknown, ended, expired, or its person is deactivated. */
    public Optional<Authenticated> authenticate(@Nullable String presented) {
        if (!looksLikeSession(presented)) {
            return Optional.empty();
        }
        Instant now = clock.instant();
        return sessions.findByTokenHash(ExchangeTokenService.hash(presented))
                .filter(s -> usable(s, now))
                .flatMap(s -> users.findById(s.userId()).filter(OrganizationUser::isActive)
                        .flatMap(u -> organizations.findById(s.organizationId())
                                .map(org -> new Authenticated(sessions.update(s.usedAt(now)), org, u))));
    }

    /** Whether a known session may still be used; a revoked or expired one is refused and audited. */
    private boolean usable(CliSession s, Instant now) {
        if (s.isActive(now)) {
            return true;
        }
        String reason = s.status() != TokenStatus.ACTIVE ? "the CLI session is " + s.status().name()
                .toLowerCase(java.util.Locale.ROOT) : "the CLI session has expired";
        audit.record(AuditEvent.of(s.organizationId(), AuditAction.CREDENTIAL_READ_REFUSED).actor(s.userId())
                .subject(s.userId()).with("application", "cli: " + s.client()).with("via", "session")
                .with("reason", reason).detail("cli: " + s.client() + ": " + reason));
        return false;
    }

    /** The person's own CLI sessions, newest first. */
    public List<CliSession> list(Principal principal) {
        return sessions.findByOrganizationIdAndUserIdOrderByCreatedAtDesc(principal.org().id(),
                principal.user().id());
    }

    /** The person or an organization admin ends a session. */
    @Transactional
    public void revoke(Principal principal, UUID sessionId) {
        CliSession session = sessions.findByIdAndOrganizationId(sessionId, principal.org().id())
                .filter(s -> principal.admin() || s.userId().equals(principal.user().id()))
                .orElseThrow(() -> CredrosterException.notFound("CLI session"));
        end(session, principal.user().id());
    }

    /** How many sessions {@link #endAll} ended. */
    public record Ended(long browserSessions, int cliSessions) {
    }

    /**
     * An admin ends all of a person's browser and CLI sessions without deactivating them: the next sign-in brings what
     * the identity provider says now (their groups and teams). For the runbook "remove them from the group, then end
     * their Credroster sessions" when the identity provider does not use SCIM.
     */
    @Transactional
    public Ended endAll(Principal admin, UUID userId) {
        admin.requireAdmin();
        OrganizationUser person = users.findByIdAndOrganizationId(userId, admin.org().id())
                .filter(OrganizationUser::isPerson).orElseThrow(() -> CredrosterException.notFound("person"));
        if (person.id().equals(admin.user().id())) {
            throw CredrosterException.invalid("You cannot end your own sessions here. Sign out instead.");
        }
        long browser = person.email() == null ? 0 : browserSessions.revokeAll(person.email());
        int cli = 0;
        Instant now = clock.instant();
        for (CliSession session : sessions.findByOrganizationIdAndUserIdOrderByCreatedAtDesc(admin.org().id(),
                person.id())) {
            if (session.isActive(now)) {
                end(session, admin.user().id());
                cli++;
            }
        }
        audit.record(AuditEvent.of(admin.org().id(), AuditAction.SESSIONS_ENDED).actor(admin.user().id())
                .subject(person.id()).target("user", person.id()).with("browserSessions", browser)
                .with("cliSessions", cli).detail(browser + " browser, " + cli + " CLI"));
        return new Ended(browser, cli);
    }

    /** {@code credroster logout}: the session ends itself. */
    @Transactional
    public void logout(UUID sessionId) {
        sessions.findById(sessionId).ifPresent(s -> end(s, s.userId()));
    }

    private void end(CliSession session, UUID actor) {
        if (session.status() == TokenStatus.REVOKED) {
            return;
        }
        sessions.update(session.withStatus(TokenStatus.REVOKED));
        audit.record(AuditEvent.of(session.organizationId(), AuditAction.CLI_SESSION_REVOKED).actor(actor)
                .subject(session.userId()).target("cli_session", session.id()).with("client", session.client())
                .detail(session.client()));
    }

    /** The team values a session keeps from the browser session that approved it. */
    public List<String> teamClaims(UUID sessionId) {
        return sessions.findById(sessionId).map(s -> read(s.teamClaims())).orElse(List.of());
    }

    private String write(List<String> values) {
        try {
            return json.writeValueAsString(values);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private List<String> read(@Nullable String stored) {
        if (stored == null || stored.isBlank()) {
            return List.of();
        }
        try {
            List<String> values = json.readValue(stored, Argument.listOf(String.class));
            return values == null ? List.of() : values;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static String s256(String verifier) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String random() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
