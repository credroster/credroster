package dev.credroster.org;

import io.micronaut.security.authentication.Authentication;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IdentityTest {

    private static Authentication auth(Map<String, Object> claims) {
        return Authentication.build("subject", List.of(), claims);
    }

    @Test
    void usesAVerifiedEmail() {
        Optional<Identity> identity = Identity.from(auth(Map.of("email", "Ada@Example.com",
                "email_verified", true, "name", "Ada")), true);
        assertTrue(identity.isPresent());
        assertEquals("ada@example.com", identity.get().email());
        assertEquals("Ada", identity.get().name());
    }

    @Test
    void acceptsEmailVerifiedAsTheStringTrue() {
        assertTrue(Identity.from(auth(Map.of("email", "ada@example.com", "email_verified", "true")), true).isPresent());
    }

    @Test
    void rejectsAnUnverifiedEmailWhenVerificationIsRequired() {
        assertTrue(Identity.from(auth(Map.of("email", "attacker@org-domain.com", "email_verified", false)), true)
                .isEmpty(), "email_verified=false must not be trusted");
    }

    @Test
    void rejectsAnEmailWithNoVerifiedClaimWhenVerificationIsRequired() {
        assertTrue(Identity.from(auth(Map.of("email", "attacker@org-domain.com")), true).isEmpty(),
                "a missing email_verified is treated as not verified by default");
    }

    @Test
    void doesNotFallBackToPreferredUsernameWhenVerificationIsRequired() {
        // preferred_username is often user-settable, so it must not stand in for a verified email.
        assertTrue(Identity.from(auth(Map.of("preferred_username", "root@example.com")), true).isEmpty());
    }

    @Test
    void withoutVerificationKeepsTheOlderFallbackChain() {
        assertTrue(Identity.from(auth(Map.of("email", "ada@example.com")), false).isPresent());
        assertEquals("root@example.com",
                Identity.from(auth(Map.of("preferred_username", "root@example.com")), false).orElseThrow().email());
    }
}
