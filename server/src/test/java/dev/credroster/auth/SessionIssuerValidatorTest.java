package dev.credroster.auth;

import io.micronaut.http.HttpRequest;
import io.micronaut.security.token.Claims;
import io.micronaut.security.token.MapClaims;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SessionIssuerValidatorTest {

    private final SessionIssuerValidator<HttpRequest<?>> validator = new SessionIssuerValidator<>("credroster");

    private static Claims issuedBy(String iss) {
        return new MapClaims(java.util.Map.of(Claims.ISSUER, iss));
    }

    private static Claims noIssuer() {
        return new MapClaims(java.util.Map.of(Claims.SUBJECT, "x"));
    }

    @Test
    void sessionsNeedCredrostersExactIssuer() {
        HttpRequest<?> api = HttpRequest.GET("/api/context");
        assertTrue(validator.validate(issuedBy("credroster"), api));
        assertFalse(validator.validate(issuedBy("https://id.example.com/realms/test"), api));
        assertFalse(validator.validate(issuedBy("https://evil.example.com/credroster"), api));
        assertFalse(validator.validate(issuedBy("Credroster"), api));
        assertFalse(validator.validate(noIssuer(), api));
    }

    @Test
    void theSignInsIdTokenCheckIsLetThrough() {
        Claims provider = issuedBy("https://id.example.com/realms/test");
        assertTrue(validator.validate(provider, null));
        assertTrue(validator.validate(provider, HttpRequest.GET("/oauth/callback/oidc?code=x&state=y")));
        assertFalse(validator.validate(provider, HttpRequest.GET("/oauth/callbackx")));
        assertFalse(validator.validate(provider, HttpRequest.GET("/oauth/login/oidc")));
    }

    @Test
    void anApplicationNameIsRequired() {
        assertThrows(IllegalStateException.class, () -> new SessionIssuerValidator<>(" "));
    }
}
