package dev.credroster.auth;

import io.micronaut.context.annotation.Value;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.http.HttpRequest;
import io.micronaut.security.token.Claims;
import io.micronaut.security.token.jwt.validator.GenericJwtClaimsValidator;
import jakarta.inject.Singleton;

/**
 * A backstop: accepts a JWT as a session only when Credroster issued it, that is, when its {@code iss} is exactly the
 * application name. Browser sessions are server-side ({@code authentication: session}) and bearer JWTs are off, so no
 * JWT reaches here as a session today and none carries Credroster's issuer: this refuses them all. It matters if a JWT
 * reader is ever turned back on.
 *
 * <p>Why: Micronaut trusts the identity provider's signing keys (its {@code jwks_uri}) for every JWT it validates, so
 * it can check the ID token at sign-in. Any token the provider signs (an access token for another client in the realm,
 * or, with Google or Entra ID, a token for any app at all) would otherwise pass as a session.
 *
 * <p>The sign-in itself still validates the provider's ID token through the same validators. Micronaut calls them for
 * it with the OIDC callback request, or with no request at all, and both are let through here.
 */
@Singleton
public class SessionIssuerValidator<T> implements GenericJwtClaimsValidator<T> {

    /** Where the provider sends the browser back after sign-in (the oauth2 module's default callback route). */
    static final String CALLBACK_PREFIX = "/oauth/callback/";

    private final String issuer;

    public SessionIssuerValidator(@Value("${micronaut.application.name}") String issuer) {
        if (issuer == null || issuer.isBlank()) {
            throw new IllegalStateException("micronaut.application.name must be set: it is the session issuer");
        }
        this.issuer = issuer;
    }

    @Override
    public boolean validate(Claims claims, @Nullable T request) {
        if (request == null) {
            return true; // the sign-in's ID token check, which passes no request
        }
        if (request instanceof HttpRequest<?> http && http.getPath().startsWith(CALLBACK_PREFIX)) {
            return true; // the sign-in's ID token check, on the callback request
        }
        Object iss = claims.get(Claims.ISSUER);
        return iss != null && issuer.equals(iss.toString());
    }
}
