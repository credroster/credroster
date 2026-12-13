package dev.credroster.session;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import dev.credroster.org.DefaultOrganization;
import dev.credroster.org.Organization;
import dev.credroster.org.OrganizationService;
import dev.credroster.org.OrganizationUser;
import dev.credroster.org.Principal;
import dev.credroster.org.UserStatus;
import dev.credroster.support.ForeignIdpKey;
import dev.credroster.support.MutableClock;
import io.micronaut.context.annotation.Property;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.MediaType;
import io.micronaut.http.MutableHttpRequest;
import io.micronaut.http.client.DefaultHttpClientConfiguration;
import io.micronaut.http.client.HttpClient;
import io.micronaut.http.client.exceptions.HttpClientResponseException;
import io.micronaut.http.cookie.Cookie;
import io.micronaut.runtime.server.EmbeddedServer;
import io.micronaut.security.authentication.Authentication;
import io.micronaut.security.filters.SecurityFilter;
import io.micronaut.session.Session;
import io.micronaut.session.http.CookieHttpSessionIdGenerator;
import io.micronaut.session.http.HttpSessionFilter;
import io.micronaut.test.extensions.junit5.annotation.MicronautTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Browser sessions are server-side: the SESSION cookie holds a random id, and the row in browser_session is the
 * session. Covers signing in with it, ending it (logout, deactivation, idle and absolute expiry), a fresh id at sign-in,
 * and that no JWT, the identity provider's included, is accepted as a session (review 2026-12-03, finding 01).
 */
@MicronautTest(transactional = false)
@Property(name = "credroster.test.foreign-idp", value = "true")
@Property(name = "credroster.public-url", value = "https://credroster.example.com")
class BrowserSessionTest {

    @Inject
    EmbeddedServer server;

    @Inject
    JdbcSessionStore store;

    @Inject
    BrowserSessionRepository rows;

    @Inject
    CookieHttpSessionIdGenerator cookies;

    @Inject
    FreshSessionLoginHandler login;

    @Inject
    OrganizationService organizations;

    @Inject
    DefaultOrganization defaultOrganization;

    @Inject
    ForeignIdpKey idp;

    @Inject
    MutableClock clock;

    HttpClient http;

    @BeforeEach
    void client() {
        DefaultHttpClientConfiguration config = new DefaultHttpClientConfiguration();
        config.setFollowRedirects(false);
        http = HttpClient.create(server.getURL(), config);
    }

    @AfterEach
    void close() {
        http.close();
    }

    @Test
    void aStoredSessionSignsIn() {
        StoredSession session = signedIn(email("signs-in"));
        assertEquals(HttpStatus.OK, status(HttpRequest.GET("/api/context").cookie(cookie(session))));
    }

    @Test
    void onlyAHashOfTheIdIsStored() {
        String email = email("hash");
        StoredSession session = signedIn(email);
        assertFalse(rows.existsById(session.getId()), "the id itself is not a key");
        BrowserSession row = rows.findById(JdbcSessionStore.hash(session.getId())).orElseThrow();
        assertFalse(row.attributes().contains(session.getId()));
        assertEquals(email, row.email());
    }

    @Test
    void anUnknownIdIsNotASession() {
        StoredSession unsaved = store.newSession();
        assertEquals(HttpStatus.UNAUTHORIZED, status(HttpRequest.GET("/api/context").cookie(cookie(unsaved))));
    }

    @Test
    void logoutEndsTheSessionOnTheServer() {
        StoredSession session = signedIn(email("logout"));
        HttpResponse<?> response = send(HttpRequest.GET("/oauth/logout").cookie(cookie(session)));
        assertTrue(response.getStatus().getCode() >= 300 && response.getStatus().getCode() < 400, "redirects");
        String setCookie = String.join("\n", response.getHeaders().getAll("Set-Cookie"));
        assertTrue(setCookie.contains("SESSION=;") || setCookie.contains("SESSION=\"\""), setCookie);
        assertTrue(setCookie.contains("Max-Age=0"), "the cookie is cleared: " + setCookie);
        assertFalse(rows.existsById(JdbcSessionStore.hash(session.getId())), "the row is gone");
        assertEquals(HttpStatus.UNAUTHORIZED, status(HttpRequest.GET("/api/context").cookie(cookie(session))),
                "a copy of the cookie no longer works");
    }

    @Test
    void anEndedSessionIsMarkedExpired() {
        StoredSession session = signedIn(email("ended"));
        rows.touch(JdbcSessionStore.hash(session.getId()), clock.instant().minus(store.idle()).minusSeconds(1));
        HttpResponse<?> response = send(HttpRequest.GET("/api/context").cookie(cookie(session)));
        assertEquals(HttpStatus.UNAUTHORIZED, response.getStatus());
        assertEquals("true", response.getHeaders().get(SessionExpiredHeader.HEADER),
                "the browser still sent a cookie, so this is a session that ended");
    }

    @Test
    void noCookieIsSignedOutNotExpired() {
        HttpResponse<?> response = send(HttpRequest.GET("/api/context"));
        assertEquals(HttpStatus.UNAUTHORIZED, response.getStatus());
        assertEquals(null, response.getHeaders().get(SessionExpiredHeader.HEADER),
                "after a logout the cookie is gone: signed out, not expired");
    }

    @Test
    void aLiveSessionIsNotMarked() {
        StoredSession session = signedIn(email("live"));
        HttpResponse<?> response = send(HttpRequest.GET("/api/context").cookie(cookie(session)));
        assertEquals(HttpStatus.OK, response.getStatus());
        assertEquals(null, response.getHeaders().get(SessionExpiredHeader.HEADER));
    }

    @Test
    void theCookieIsSecureHttpOnlyAndLax() {
        StoredSession session = signedIn(email("flags"));
        HttpResponse<?> response = send(HttpRequest.GET("/oauth/logout").cookie(cookie(session)));
        String setCookie = String.join("\n", response.getHeaders().getAll("Set-Cookie"));
        assertTrue(setCookie.contains("HTTPOnly") || setCookie.contains("HttpOnly"), setCookie);
        assertTrue(setCookie.contains("Secure"), "public-url is https: " + setCookie);
        assertTrue(setCookie.contains("SameSite=Lax"), setCookie);
    }

    @Test
    void deactivatingAPersonEndsTheirSessions() {
        String email = email("deactivated");
        StoredSession first = signedIn(email);
        StoredSession second = signedIn(email);
        assertEquals(HttpStatus.OK, status(HttpRequest.GET("/api/context").cookie(cookie(first))));
        Organization org = defaultOrganization.get();
        OrganizationUser person = organizations.findPersonByEmail(org.id(), email).orElseThrow();

        organizations.setStatus(new Principal(org, person, true), person.id(), UserStatus.DEACTIVATED);

        assertEquals(0, rows.countByEmail(email));
        assertEquals(HttpStatus.UNAUTHORIZED, status(HttpRequest.GET("/api/context").cookie(cookie(first))));
        assertEquals(HttpStatus.UNAUTHORIZED, status(HttpRequest.GET("/api/context").cookie(cookie(second))));
    }

    @Test
    void anIdleSessionEnds() {
        StoredSession session = signedIn(email("idle"));
        String hash = JdbcSessionStore.hash(session.getId());
        rows.touch(hash, clock.instant().minus(store.idle()).minusSeconds(1));
        assertEquals(HttpStatus.UNAUTHORIZED, status(HttpRequest.GET("/api/context").cookie(cookie(session))));
        assertFalse(rows.existsById(hash), "an ended session is deleted when presented");
    }

    @Test
    void aSessionEndsAtItsAbsoluteLimitHoweverActive() {
        StoredSession session = signedIn(email("absolute"));
        String hash = JdbcSessionStore.hash(session.getId());
        BrowserSession row = rows.findById(hash).orElseThrow();
        rows.update(new BrowserSession(hash, row.email(), row.attributes(), row.createdAt(), clock.instant(),
                clock.instant().minusSeconds(1)));
        assertEquals(HttpStatus.UNAUTHORIZED, status(HttpRequest.GET("/api/context").cookie(cookie(session))));
    }

    @Test
    void thePurgeDeletesEndedSessionsOnly() {
        StoredSession live = signedIn(email("purge-live"));
        StoredSession idle = signedIn(email("purge-idle"));
        rows.touch(JdbcSessionStore.hash(idle.getId()), clock.instant().minus(store.idle()).minusSeconds(1));
        store.purgeExpired();
        assertTrue(rows.existsById(JdbcSessionStore.hash(live.getId())));
        assertFalse(rows.existsById(JdbcSessionStore.hash(idle.getId())));
    }

    @Test
    void signingInAlwaysStartsAFreshSession() throws Exception {
        StoredSession planted = signedIn(email("planted"));
        MutableHttpRequest<?> callback = HttpRequest.GET("/oauth/callback/oidc");
        callback.setAttribute(HttpSessionFilter.SESSION_ATTRIBUTE, planted);

        String victim = email("victim");
        login.loginSuccess(authentication(victim), callback);

        Session fresh = callback.getAttribute(HttpSessionFilter.SESSION_ATTRIBUTE, Session.class).orElseThrow();
        assertNotEquals(planted.getId(), fresh.getId(), "sign-in issues a new id");
        assertEquals(victim, fresh.get(SecurityFilter.AUTHENTICATION, Authentication.class)
                .orElseThrow().getAttributes().get("email"));
        String plantedHash = JdbcSessionStore.hash(planted.getId());
        for (int i = 0; i < 50 && rows.existsById(plantedHash); i++) {
            Thread.sleep(20); // the old session is deleted without waiting
        }
        assertFalse(rows.existsById(plantedHash), "the planted session is deleted");
    }

    @Test
    void theAuthenticationSurvivesTheRoundTrip() {
        Authentication auth = Authentication.build("someone", List.of(), Map.of(
                "email", email("round-trip"), "email_verified", true,
                "groups", List.of("/team/credroster-admins"),
                "realm_access", Map.of("roles", List.of("credroster-admins")),
                "auth_time", new Date(1_700_000_000_000L)));
        StoredSession session = store.newSession();
        session.put(SecurityFilter.AUTHENTICATION, auth);
        store.save(session).join();

        StoredSession read = store.findSession(session.getId()).join().orElseThrow();
        Authentication back = read.get(SecurityFilter.AUTHENTICATION, Authentication.class).orElseThrow();
        assertEquals("someone", back.getName());
        assertEquals(List.of("/team/credroster-admins"), back.getAttributes().get("groups"));
        assertEquals(Map.of("roles", List.of("credroster-admins")), back.getAttributes().get("realm_access"));
        assertEquals(1_700_000_000L, ((Number) back.getAttributes().get("auth_time")).longValue());
        assertFalse(read.isNew());
        assertFalse(read.isModified(), "reading a session does not make it dirty");
    }

    @Test
    void providerTokenIsRefusedAsBearer() throws Exception {
        assertEquals(HttpStatus.UNAUTHORIZED, status(HttpRequest.GET("/api/context").bearerAuth(providerToken())));
    }

    @Test
    void providerTokenIsRefusedAsCookie() throws Exception {
        String token = providerToken();
        assertEquals(HttpStatus.UNAUTHORIZED,
                status(HttpRequest.GET("/api/context").cookie(Cookie.of("JWT", token))));
    }

    // ---- helpers ----

    private static String email(String who) {
        return who + "-" + UUID.randomUUID().toString().substring(0, 8) + "@example.com";
    }

    private static Authentication authentication(String email) {
        return Authentication.build(email, List.of(), Map.of("email", email, "email_verified", true));
    }

    private StoredSession signedIn(String email) {
        StoredSession session = store.newSession();
        session.put(SecurityFilter.AUTHENTICATION, authentication(email));
        return store.save(session).join();
    }

    private Cookie cookie(Session session) {
        return Cookie.of("SESSION", cookies.cookieValueFromSession(session));
    }

    /** What another client in the realm, or another app using the same provider, would hold for this person. */
    private String providerToken() throws Exception {
        Instant now = Instant.now();
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .issuer("https://id.example.com/realms/test")
                .audience("some-other-client")
                .subject(UUID.randomUUID().toString())
                .issueTime(Date.from(now))
                .expirationTime(Date.from(now.plusSeconds(300)))
                .claim("email", email("provider"))
                .claim("email_verified", true)
                .claim("groups", List.of("credroster-admins"))
                .build();
        SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.RS256), claims);
        jwt.sign(new RSASSASigner(idp.privateKey()));
        return jwt.serialize();
    }

    private HttpStatus status(MutableHttpRequest<?> request) {
        return send(request).getStatus();
    }

    private HttpResponse<?> send(MutableHttpRequest<?> request) {
        try {
            return http.toBlocking().exchange(request.accept(MediaType.APPLICATION_JSON), String.class);
        } catch (HttpClientResponseException e) {
            return e.getResponse();
        }
    }
}
