package dev.credroster.org;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MembershipRulesTest {

    private static Organization org(String domain) {
        return Organization.create(UUID.randomUUID(), "Acme", "acme", domain, null, "memory", Instant.now());
    }

    @Test
    void domainMatchIsExactAndCaseInsensitive() {
        Organization acme = org("Example.com");
        assertTrue(MembershipService.domainMatches(acme, "Alice@example.COM"));
        assertFalse(MembershipService.domainMatches(acme, "alice@evil-example.com"));
        assertFalse(MembershipService.domainMatches(acme, "alice@example.com.evil.org"));
    }

    @Test
    void noDomainMeansNobodyJoinsOnTheirOwn() {
        assertFalse(MembershipService.domainMatches(org(null), "alice@example.com"));
        assertFalse(MembershipService.domainMatches(org(" "), "alice@example.com"));
    }

    @Test
    void identityNormalizesAndValidatesEmails() {
        assertTrue(Identity.isEmail("a@b.co"));
        assertFalse(Identity.isEmail("not an email"));
        assertFalse(Identity.isEmail("a@b"));
    }
}
