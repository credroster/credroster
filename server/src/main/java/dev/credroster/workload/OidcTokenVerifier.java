package dev.credroster.workload;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSVerifier;
import com.nimbusds.jose.crypto.ECDSAVerifier;
import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jose.jwk.ECKey;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import dev.credroster.source.SourceHttp;
import io.micronaut.serde.ObjectMapper;
import jakarta.inject.Singleton;

import java.io.IOException;
import java.text.ParseException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Verifies a workload's OIDC token against its issuer: the issuer's keys come from its discovery document's
 * {@code jwks_uri} (cached, refreshed when a token names a key not seen yet). Only asymmetric signatures (RSA, EC) are
 * accepted; expiry and not-before are checked with a minute of leeway. Audience and claims are the policy's business.
 */
@Singleton
public class OidcTokenVerifier {

    private static final Set<JWSAlgorithm> ALLOWED = Set.of(JWSAlgorithm.RS256, JWSAlgorithm.RS384,
            JWSAlgorithm.RS512, JWSAlgorithm.PS256, JWSAlgorithm.PS384, JWSAlgorithm.PS512, JWSAlgorithm.ES256,
            JWSAlgorithm.ES384, JWSAlgorithm.ES512);
    private static final Duration LEEWAY = Duration.ofSeconds(60);
    private static final Duration CACHE = Duration.ofMinutes(10);
    /** The least time between two fetches of one issuer's keys, whether or not the last one worked. */
    private static final Duration REFETCH = Duration.ofSeconds(30);

    /** Why a token was refused; the message is for logs and the caller, never includes the token. */
    public static class InvalidToken extends Exception {
        public InvalidToken(String message) {
            super(message);
        }
    }

    private record Keys(JWKSet set, Instant fetchedAt) {
    }

    private final SourceHttp http;
    private final ObjectMapper json;
    private final Clock clock;
    private final Map<String, Keys> keys = new ConcurrentHashMap<>();
    private final Map<String, Instant> attempts = new ConcurrentHashMap<>();

    public OidcTokenVerifier(SourceHttp http, ObjectMapper json, Clock clock) {
        this.http = http;
        this.json = json;
        this.clock = clock;
    }

    /** The issuer a token claims, read without verifying it (to choose which policies to try). */
    public static String unverifiedIssuer(String token) throws InvalidToken {
        try {
            String iss = SignedJWT.parse(token).getJWTClaimsSet().getIssuer();
            if (iss == null || iss.isBlank()) {
                throw new InvalidToken("the token has no issuer");
            }
            return iss;
        } catch (ParseException e) {
            throw new InvalidToken("not a signed JWT");
        }
    }

    /** Verifies the signature (with {@code issuer}'s keys), the issuer, expiry and not-before. Returns the claims. */
    public JWTClaimsSet verify(String token, String issuer) throws InvalidToken {
        SignedJWT jwt;
        JWTClaimsSet claims;
        try {
            jwt = SignedJWT.parse(token);
            claims = jwt.getJWTClaimsSet();
        } catch (ParseException e) {
            throw new InvalidToken("not a signed JWT");
        }
        if (!ALLOWED.contains(jwt.getHeader().getAlgorithm())) {
            throw new InvalidToken("signature algorithm " + jwt.getHeader().getAlgorithm() + " is not accepted");
        }
        if (!issuer.equals(claims.getIssuer())) {
            throw new InvalidToken("the token is from another issuer");
        }
        Instant now = clock.instant();
        if (claims.getExpirationTime() == null || claims.getExpirationTime().toInstant().plus(LEEWAY).isBefore(now)) {
            throw new InvalidToken("the token has expired");
        }
        if (claims.getNotBeforeTime() != null && claims.getNotBeforeTime().toInstant().minus(LEEWAY).isAfter(now)) {
            throw new InvalidToken("the token is not valid yet");
        }
        String kid = jwt.getHeader().getKeyID();
        JWK key = find(issuer, kid, false).or(() -> find(issuer, kid, true))
                .orElseThrow(() -> new InvalidToken("the issuer has no key " + kid));
        try {
            JWSVerifier verifier = key instanceof RSAKey rsa ? new RSASSAVerifier(rsa)
                    : key instanceof ECKey ec ? new ECDSAVerifier(ec) : null;
            if (verifier == null || !jwt.verify(verifier)) {
                throw new InvalidToken("the signature does not verify");
            }
        } catch (JOSEException e) {
            throw new InvalidToken("the signature does not verify");
        }
        return claims;
    }

    private Optional<JWK> find(String issuer, String kid, boolean refresh) {
        Keys cached = keys.get(issuer);
        boolean stale = cached == null || cached.fetchedAt().plus(CACHE).isBefore(clock.instant());
        // The caller is anonymous and a token can name any key id, so fetches are throttled per issuer: an unknown
        // key id cannot make Credroster hammer the issuer, and an issuer that is down is not retried on every request.
        if ((refresh || stale) && mayFetch(issuer)) {
            cached = fetch(issuer).orElse(cached);
            if (cached != null) {
                keys.put(issuer, cached);
            }
        }
        if (cached == null) {
            return Optional.empty();
        }
        List<JWK> all = cached.set().getKeys();
        if (kid == null) {
            return all.size() == 1 ? Optional.of(all.get(0)) : Optional.empty();
        }
        return Optional.ofNullable(cached.set().getKeyByKeyId(kid));
    }

    /** True, and records the attempt, if the issuer's keys have not been fetched in the last {@link #REFETCH}. */
    private boolean mayFetch(String issuer) {
        Instant now = clock.instant();
        boolean[] allowed = {false};
        attempts.compute(issuer, (k, last) -> {
            if (last == null || !last.plus(REFETCH).isAfter(now)) {
                allowed[0] = true;
                return now;
            }
            return last;
        });
        return allowed[0];
    }

    private Optional<Keys> fetch(String issuer) {
        String base = issuer.endsWith("/") ? issuer.substring(0, issuer.length() - 1) : issuer;
        Optional<SourceHttp.Result> discovery = http.get(base + "/.well-known/openid-configuration",
                Map.of("Accept", "application/json"));
        if (discovery.isEmpty() || discovery.get().status() != 200) {
            return Optional.empty();
        }
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> doc = json.readValue(discovery.get().body(), Map.class);
            Object jwksUri = doc.get("jwks_uri");
            if (jwksUri == null) {
                return Optional.empty();
            }
            Optional<SourceHttp.Result> jwks = http.get(jwksUri.toString(), Map.of("Accept", "application/json"));
            if (jwks.isEmpty() || jwks.get().status() != 200) {
                return Optional.empty();
            }
            return Optional.of(new Keys(JWKSet.parse(jwks.get().body()), clock.instant()));
        } catch (IOException | ParseException | RuntimeException e) {
            return Optional.empty();
        }
    }
}
