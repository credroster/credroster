package dev.credroster.support;

import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;

/**
 * A local OpenID Connect issuer: a discovery document, a JWKS with one RSA key, and tokens it signs on request (for
 * workload identity tests).
 */
public class FakeIssuer implements AutoCloseable {

    private final HttpServer server;
    private volatile String reportedIssuer;
    private volatile int status = 200;

    public FakeIssuer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/.well-known/openid-configuration", exchange -> {
            String issuer = reportedIssuer != null ? reportedIssuer : url();
            String body = "{\"issuer\":\"" + issuer + "\",\"authorization_endpoint\":\"" + url() + "/auth\","
                    + "\"token_endpoint\":\"" + url() + "/token\",\"jwks_uri\":\"" + url() + "/jwks\"}";
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.createContext("/jwks", exchange -> {
            byte[] bytes = new com.nimbusds.jose.jwk.JWKSet(key.toPublicJWK()).toString().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
    }

    private final com.nimbusds.jose.jwk.RSAKey key = newKey("k1");

    static com.nimbusds.jose.jwk.RSAKey newKey(String kid) {
        try {
            return new com.nimbusds.jose.jwk.gen.RSAKeyGenerator(2048).keyID(kid).generate();
        } catch (com.nimbusds.jose.JOSEException e) {
            throw new IllegalStateException(e);
        }
    }

    /** A token from this issuer with these claims, for this audience, valid for {@code ttl} (negative: expired). */
    public String token(String audience, java.util.Map<String, Object> claims, java.time.Duration ttl) {
        return sign(key, url(), audience, claims, ttl);
    }

    /** A token that claims to be from this issuer but is signed with another key under the same key id. */
    public String forgedToken(String audience, java.util.Map<String, Object> claims) {
        return sign(newKey("k1"), url(), audience, claims, java.time.Duration.ofMinutes(5));
    }

    private static String sign(com.nimbusds.jose.jwk.RSAKey with, String issuer, String audience,
                               java.util.Map<String, Object> claims, java.time.Duration ttl) {
        try {
            java.time.Instant now = java.time.Instant.now();
            com.nimbusds.jwt.JWTClaimsSet.Builder b = new com.nimbusds.jwt.JWTClaimsSet.Builder().issuer(issuer)
                    .audience(audience).issueTime(java.util.Date.from(now))
                    .expirationTime(java.util.Date.from(now.plus(ttl)));
            claims.forEach(b::claim);
            com.nimbusds.jwt.SignedJWT jwt = new com.nimbusds.jwt.SignedJWT(new com.nimbusds.jose.JWSHeader.Builder(
                    com.nimbusds.jose.JWSAlgorithm.RS256).keyID(with.getKeyID()).build(), b.build());
            jwt.sign(new com.nimbusds.jose.crypto.RSASSASigner(with));
            return jwt.serialize();
        } catch (com.nimbusds.jose.JOSEException e) {
            throw new IllegalStateException(e);
        }
    }

    public String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    /** Makes the discovery document claim a different issuer. */
    public void reportAs(String issuer) {
        this.reportedIssuer = issuer;
    }

    public void respondWith(int status) {
        this.status = status;
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
