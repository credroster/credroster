package dev.credroster.source;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

class OutboundUrlGuardTest {

    private final OutboundUrlGuard strict = new OutboundUrlGuard(false);

    @Test
    void rejectsNonHttpSchemes() {
        assertThrows(IllegalArgumentException.class, () -> strict.check("file:///etc/passwd"));
        assertThrows(IllegalArgumentException.class, () -> strict.check("ftp://example.com/x"));
    }

    @Test
    void rejectsPlainHttpAndLocalAddressesWhenStrict() {
        assertThrows(IllegalArgumentException.class, () -> strict.check("http://example.com/"));
        assertThrows(IllegalArgumentException.class, () -> strict.check("https://127.0.0.1/"));
        assertThrows(IllegalArgumentException.class, () -> strict.check("https://169.254.169.254/latest"));
        assertThrows(IllegalArgumentException.class, () -> strict.check("https://10.1.2.3/"));
        assertThrows(IllegalArgumentException.class, () -> strict.check("https://192.168.0.5/"));
        assertThrows(IllegalArgumentException.class, () -> strict.check("https://[::1]/"));
        assertThrows(IllegalArgumentException.class, () -> strict.check("https://[fd00::1]/"));
    }

    @Test
    void allowsPrivateHostsWhenConfigured() {
        OutboundUrlGuard lax = new OutboundUrlGuard(true);
        assertDoesNotThrow(() -> lax.check("http://localhost:8080/probe"));
    }
}
