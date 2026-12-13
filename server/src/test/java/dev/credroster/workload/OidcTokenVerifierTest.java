package dev.credroster.workload;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import dev.credroster.source.OutboundUrlGuard;
import dev.credroster.source.SourceHttp;
import dev.credroster.support.MutableClock;
import io.micronaut.serde.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Date;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** The token endpoint is anonymous, so what a caller can make Credroster fetch from an issuer is limited. */
class OidcTokenVerifierTest {

    static final String ISSUER = "https://issuer.example";

    /** An issuer that counts how often it is asked, and can be made to fail. */
    static class CountingIssuer extends SourceHttp {
        final AtomicInteger requests = new AtomicInteger();
        volatile boolean down;
        final RSAKey key;

        CountingIssuer(RSAKey key) {
            super(null, new OutboundUrlGuard(true));
            this.key = key;
        }

        @Override
        public Optional<Result> get(String url, Map<String, String> headers) {
            requests.incrementAndGet();
            if (down) {
                return Optional.empty();
            }
            String body = url.endsWith("/jwks") ? new JWKSet(key.toPublicJWK()).toString()
                    : "{\"issuer\":\"" + ISSUER + "\",\"jwks_uri\":\"" + ISSUER + "/jwks\"}";
            return Optional.of(new Result(200, Map.of(), body));
        }
    }

    static String token(RSAKey key, String kid) throws Exception {
        SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(kid).build(),
                new JWTClaimsSet.Builder().issuer(ISSUER).audience("credroster")
                        .expirationTime(new Date(System.currentTimeMillis() + 300_000)).build());
        jwt.sign(new RSASSASigner(key));
        return jwt.serialize();
    }

    @Test
    void anUnknownKeyIdCannotMakeCredrosterRefetchTheIssuersKeysOnEveryRequest() throws Exception {
        RSAKey key = new RSAKeyGenerator(2048).keyID("k1").generate();
        CountingIssuer issuer = new CountingIssuer(key);
        MutableClock clock = new MutableClock();
        OidcTokenVerifier verifier = new OidcTokenVerifier(issuer, ObjectMapper.create(Map.of()), clock);

        assertDoesNotThrow(() -> verifier.verify(token(key, "k1"), ISSUER));
        int afterFirst = issuer.requests.get();
        assertEquals(2, afterFirst, "one discovery document and one key set");

        for (int i = 0; i < 20; i++) {
            String forged = token(key, "unknown-" + i);
            assertThrows(OidcTokenVerifier.InvalidToken.class, () -> verifier.verify(forged, ISSUER));
        }
        assertEquals(afterFirst, issuer.requests.get(), "no further fetches within the minimum interval");

        // A key the issuer rotates in is still picked up once the interval has passed.
        clock.advance(Duration.ofSeconds(31));
        assertThrows(OidcTokenVerifier.InvalidToken.class, () -> verifier.verify(token(key, "rotated"), ISSUER));
        assertEquals(afterFirst + 2, issuer.requests.get());
    }

    @Test
    void anIssuerThatIsDownIsNotAskedAgainOnEveryRequest() throws Exception {
        RSAKey key = new RSAKeyGenerator(2048).keyID("k1").generate();
        CountingIssuer issuer = new CountingIssuer(key);
        issuer.down = true;
        MutableClock clock = new MutableClock();
        OidcTokenVerifier verifier = new OidcTokenVerifier(issuer, ObjectMapper.create(Map.of()), clock);

        for (int i = 0; i < 20; i++) {
            assertThrows(OidcTokenVerifier.InvalidToken.class, () -> verifier.verify(token(key, "k1"), ISSUER));
        }
        assertEquals(1, issuer.requests.get(), "one attempt, then the failure is remembered");

        issuer.down = false;
        clock.advance(Duration.ofSeconds(31));
        assertDoesNotThrow(() -> verifier.verify(token(key, "k1"), ISSUER));
    }
}
