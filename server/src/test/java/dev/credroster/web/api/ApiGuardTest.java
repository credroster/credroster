package dev.credroster.web.api;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ApiGuardTest {

    @Test
    void sameOriginPostsPass() {
        assertTrue(ApiGuard.isSameOrigin("https://acme.example.com", "acme.example.com", "same-origin"));
        assertTrue(ApiGuard.isSameOrigin("http://localhost:9091", "localhost:9091", null));
    }

    @Test
    void crossSitePostsAreRefused() {
        assertFalse(ApiGuard.isSameOrigin("https://evil.example.org", "acme.example.com", null));
        assertFalse(ApiGuard.isSameOrigin("https://acme.example.com", "acme.example.com", "cross-site"));
        assertFalse(ApiGuard.isSameOrigin("null", "acme.example.com", null));
    }

    @Test
    void requestsWithNoBrowserHeadersAreAllowed() {
        assertTrue(ApiGuard.isSameOrigin(null, "acme.example.com", null));
    }
}
