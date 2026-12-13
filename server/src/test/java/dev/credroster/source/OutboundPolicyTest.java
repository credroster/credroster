package dev.credroster.source;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.net.spi.InetAddressResolver;
import java.net.spi.InetAddressResolverProvider;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.ServiceLoader;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/** Finding 2026-12-03/04: the outbound address policy, and the resolver that applies it when a client connects. */
class OutboundPolicyTest {

    private static InetAddress ip(String literal) {
        try {
            return InetAddress.getByName(literal);
        } catch (UnknownHostException e) {
            throw new IllegalStateException(e);
        }
    }

    private static final OutboundAddressPolicy STRICT = OutboundAddressPolicy.strict();

    @Test
    void publicAddressesAreAllowed() {
        assertNull(STRICT.refusal("api.example.com", ip("93.184.215.14")));
        assertNull(STRICT.refusal("api.example.com", ip("2606:2800:21f:cb07:6820:80da:af6b:8b2c")));
    }

    @Test
    void theRangesTheReviewFoundMissingAreRefused() {
        for (String a : List.of("100.64.0.1", "100.100.100.200", "100.127.255.254", "0.1.2.3", "198.18.0.1",
                "198.19.255.255", "168.63.129.16", "64:ff9b::a9fe:a9fe", "::ffff:10.0.0.1", "::ffff:169.254.169.254",
                "fd00:ec2::254")) {
            assertNotNull(STRICT.refusal("x.example.com", ip(a)), a);
        }
    }

    @Test
    void theUsualInternalRangesAreStillRefused() {
        for (String a : List.of("127.0.0.1", "10.1.2.3", "172.16.0.1", "192.168.1.1", "169.254.169.254", "::1",
                "fe80::1", "fc00::1", "0.0.0.0", "224.0.0.1")) {
            assertNotNull(STRICT.refusal("x.example.com", ip(a)), a);
        }
    }

    @Test
    void anOperatorCanAllowPrivateHostsByNameOrNetwork() {
        OutboundAddressPolicy p = new OutboundAddressPolicy(false,
                List.of("gitlab.internal.example.com", "10.20.0.0/16", "fd12:3456::/48"));
        assertNull(p.refusal("gitlab.internal.example.com", ip("10.99.0.5")), "by name");
        assertNull(p.refusal("vault.example.com", ip("10.20.7.8")), "by network");
        assertNull(p.refusal("vault.example.com", ip("fd12:3456:0:1::5")), "by IPv6 network");
        assertNotNull(p.refusal("vault.example.com", ip("10.21.0.1")), "outside the network");
        assertTrue(p.isAllowedHost("GitLab.Internal.Example.com"), "names ignore case");
    }

    @Test
    void linkLocalAndMetadataAreRefusedEvenWhenAllowed() {
        OutboundAddressPolicy dev = new OutboundAddressPolicy(true, List.of("metadata.example.com", "169.254.0.0/16"));
        assertNull(dev.refusal("x", ip("10.0.0.1")), "the development switch allows private networks");
        assertNotNull(dev.refusal("metadata.example.com", ip("169.254.169.254")));
        assertNotNull(dev.refusal("x", ip("100.100.100.200")));
        assertNotNull(dev.refusal("x", ip("64:ff9b::a9fe:a9fe")), "metadata over NAT64");
    }

    @Test
    void theResolverIsInstalled() {
        assertTrue(ServiceLoader.load(InetAddressResolverProvider.class).stream()
                .anyMatch(p -> p.type() == OutboundResolverProvider.class));
    }

    /**
     * DNS rebinding: the name resolves to a public address when the guard checks it, and to the metadata service when
     * the client connects. The second lookup must fail.
     */
    @Test
    void aSuppliedNameThatRebindsIsRefusedWhenTheClientResolvesIt() throws Exception {
        String host = "rebind-" + System.nanoTime() + ".example.com";
        Deque<InetAddress> answers = new ArrayDeque<>(List.of(ip("93.184.215.14"), ip("169.254.169.254")));
        InetAddressResolver dns = new InetAddressResolver() {
            @Override
            public Stream<InetAddress> lookupByName(String name, LookupPolicy lookupPolicy) {
                return Stream.of(name.equals(host) ? answers.pop() : ip("93.184.215.14"));
            }

            @Override
            public String lookupByAddress(byte[] addr) {
                return "x";
            }
        };
        InetAddressResolver resolver = OutboundResolverProvider.wrap(dns);
        InetAddressResolver.LookupPolicy any = InetAddressResolver.LookupPolicy.of(InetAddressResolver.LookupPolicy.IPV4);

        // As the guard sees it: public, so the name is recorded as one an organization supplied.
        assertEquals(List.of(ip("93.184.215.14")), resolver.lookupByName(host, any).toList());
        OutboundHosts.record(host);
        // As the client sees it a moment later: the metadata service. Refused, whatever the development switch says.
        UnknownHostException refused = assertThrows(UnknownHostException.class, () -> resolver.lookupByName(host, any));
        assertTrue(refused.getMessage().contains("outbound policy"), refused.getMessage());

        // Names no organization supplied (Credroster's own database, identity provider, metadata) resolve as usual.
        assertDoesNotThrow(() -> resolver.lookupByName("db.internal", any));
    }
}
