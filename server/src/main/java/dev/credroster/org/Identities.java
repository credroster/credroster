package dev.credroster.org;

import dev.credroster.common.CredrosterException;
import io.micronaut.context.annotation.Value;
import io.micronaut.security.authentication.Authentication;
import jakarta.inject.Singleton;

import java.util.Optional;

/**
 * Reads the caller's {@link Identity} from an authenticated session, applying the deployment's
 * {@code credroster.auth.require-verified-email} policy. One bean so every entry point (requests and the session
 * endpoint) enforces email verification the same way; the IdP requirement is documented
 * next to the Keycloak setup. Set the property to {@code false} only for an identity provider that cannot send
 * {@code email_verified} and whose email is known to be verified and immutable.
 */
@Singleton
public class Identities {

    private final boolean requireVerifiedEmail;

    public Identities(@Value("${credroster.auth.require-verified-email:true}") boolean requireVerifiedEmail) {
        this.requireVerifiedEmail = requireVerifiedEmail;
    }

    public Optional<Identity> from(Authentication authentication) {
        return Identity.from(authentication, requireVerifiedEmail);
    }

    /** The identity, or a 403 when the identity provider supplied no email Credroster will trust. */
    public Identity require(Authentication authentication) {
        return from(authentication).orElseThrow(() -> CredrosterException.forbidden(
                "the identity provider did not supply a verified email address"));
    }
}
