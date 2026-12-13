package dev.credroster.source;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Which addresses Credroster may connect to for an address an organization supplied (a source, an issuer, a store, an
 * SMTP server, an audit stream). Review 2026-12-03, finding 04.
 *
 * <ul>
 *   <li><b>Never:</b> link-local ({@code 169.254.0.0/16}, {@code fe80::/10}) and the cloud metadata services
 *       ({@code 169.254.169.254}, Alibaba's {@code 100.100.100.200}, Azure's WireServer {@code 168.63.129.16}, AWS's
 *       {@code fd00:ec2::254}), {@code 0.0.0.0/8}, multicast. Not even with the allowlist: the metadata service hands
 *       out the deployment's own identity.</li>
 *   <li><b>Only when allowed:</b> loopback, private networks (RFC 1918, {@code fc00::/7}), carrier-grade NAT
 *       ({@code 100.64.0.0/10}, used by Tailscale and Kubernetes overlays), benchmarking ({@code 198.18.0.0/15}).
 *       Allowed by host name or CIDR in {@code credroster.sources.allowed-private-hosts}, or all of them with the
 *       development switch {@code credroster.sources.allow-private-hosts}.</li>
 * </ul>
 * IPv4 addresses carried inside IPv6 (IPv4-mapped {@code ::ffff:a.b.c.d}, IPv4-compatible {@code ::a.b.c.d}, NAT64
 * {@code 64:ff9b::/96}) are judged by the IPv4 address they carry, so {@code 64:ff9b::a9fe:a9fe} is the metadata
 * service.
 */
public final class OutboundAddressPolicy {

    private final boolean allowAllPrivate;
    private final Set<String> allowedHosts;
    private final List<Cidr> allowedNetworks;

    public OutboundAddressPolicy(boolean allowAllPrivate, List<String> allowedPrivate) {
        this.allowAllPrivate = allowAllPrivate;
        this.allowedHosts = allowedPrivate.stream().map(String::trim).filter(s -> !s.isEmpty() && !s.contains("/"))
                .map(s -> s.toLowerCase(Locale.ROOT)).collect(Collectors.toUnmodifiableSet());
        this.allowedNetworks = allowedPrivate.stream().map(String::trim).filter(s -> s.contains("/"))
                .map(Cidr::parse).toList();
    }

    /** No private addresses at all: the production default. */
    public static OutboundAddressPolicy strict() {
        return new OutboundAddressPolicy(false, List.of());
    }

    /** Whether every private address is allowed (the development switch). */
    public boolean allowsAllPrivate() {
        return allowAllPrivate;
    }

    /** Whether this host name is on the allowlist: Credroster may connect to it on a private address, and over http. */
    public boolean isAllowedHost(String host) {
        return allowAllPrivate || (host != null && allowedHosts.contains(host.toLowerCase(Locale.ROOT)));
    }

    /**
     * Why connecting to {@code address} for {@code host} is refused, or null when it is allowed. The reason is safe to
     * show an admin.
     */
    public String refusal(String host, InetAddress address) {
        InetAddress a = embeddedIpv4(address);
        if (isNever(a)) {
            return "the address is link-local or a cloud metadata service";
        }
        if (!isPrivate(a)) {
            return null;
        }
        if (allowAllPrivate || isAllowedHost(host) || allowedNetworks.stream().anyMatch(n -> n.contains(a))) {
            return null;
        }
        return "the address is private or local; an operator can allow it with credroster.sources.allowed-private-hosts";
    }

    /** Link-local, metadata, "this network", multicast: never allowed. */
    static boolean isNever(InetAddress a) {
        if (a.isLinkLocalAddress() || a.isMulticastAddress()) {
            return true;
        }
        byte[] b = a.getAddress();
        if (b.length == 4) {
            int first = b[0] & 0xff;
            return first == 0 // 0.0.0.0/8
                    || is(b, 100, 100, 100, 200) // Alibaba Cloud metadata
                    || is(b, 168, 63, 129, 16); // Azure WireServer
        }
        // fd00:ec2::254, AWS's IPv6 metadata address
        return b.length == 16 && (b[0] & 0xff) == 0xfd && b[1] == 0 && (b[2] & 0xff) == 0x0e && (b[3] & 0xff) == 0xc2
                && allZero(b, 4, 14) && b[14] == 0x02 && (b[15] & 0xff) == 0x54;
    }

    /** Loopback, private, carrier-grade NAT, benchmarking, unique local: allowed only when configured. */
    static boolean isPrivate(InetAddress a) {
        if (a.isAnyLocalAddress() || a.isLoopbackAddress() || a.isSiteLocalAddress()) {
            return true;
        }
        byte[] b = a.getAddress();
        if (b.length == 4) {
            int first = b[0] & 0xff;
            int second = b[1] & 0xff;
            return (first == 100 && second >= 64 && second <= 127) // 100.64.0.0/10
                    || (first == 198 && (second == 18 || second == 19)); // 198.18.0.0/15
        }
        return (b[0] & 0xfe) == 0xfc; // fc00::/7
    }

    /** The IPv4 address an IPv6 address carries (mapped, compatible or NAT64), or the address itself. */
    static InetAddress embeddedIpv4(InetAddress a) {
        if (!(a instanceof Inet6Address)) {
            return a;
        }
        byte[] b = a.getAddress();
        boolean mapped = allZero(b, 0, 10) && (b[10] & 0xff) == 0xff && (b[11] & 0xff) == 0xff;
        boolean compatible = allZero(b, 0, 12) && !(allZero(b, 12, 15) && (b[15] == 0 || b[15] == 1));
        boolean nat64 = (b[0] & 0xff) == 0x00 && (b[1] & 0xff) == 0x64 && (b[2] & 0xff) == 0xff && (b[3] & 0xff) == 0x9b
                && allZero(b, 4, 12);
        if (!mapped && !compatible && !nat64) {
            return a;
        }
        try {
            return Inet4Address.getByAddress(new byte[] {b[12], b[13], b[14], b[15]});
        } catch (UnknownHostException e) {
            return a;
        }
    }

    private static boolean is(byte[] b, int w, int x, int y, int z) {
        return (b[0] & 0xff) == w && (b[1] & 0xff) == x && (b[2] & 0xff) == y && (b[3] & 0xff) == z;
    }

    private static boolean allZero(byte[] b, int from, int to) {
        for (int i = from; i < to; i++) {
            if (b[i] != 0) {
                return false;
            }
        }
        return true;
    }

    /** A network such as {@code 10.20.0.0/16} or {@code fd12:3456::/48}. */
    record Cidr(byte[] network, int prefix) {
        static Cidr parse(String text) {
            int slash = text.indexOf('/');
            try {
                byte[] net = InetAddress.getByName(text.substring(0, slash)).getAddress();
                int prefix = Integer.parseInt(text.substring(slash + 1));
                if (prefix < 0 || prefix > net.length * 8) {
                    throw new IllegalArgumentException("bad prefix length in " + text);
                }
                return new Cidr(net, prefix);
            } catch (UnknownHostException | NumberFormatException e) {
                throw new IllegalArgumentException("not a network: " + text);
            }
        }

        boolean contains(InetAddress address) {
            byte[] b = address.getAddress();
            if (b.length != network.length) {
                return false;
            }
            int full = prefix / 8;
            for (int i = 0; i < full; i++) {
                if (b[i] != network[i]) {
                    return false;
                }
            }
            int rest = prefix % 8;
            if (rest == 0) {
                return true;
            }
            int mask = 0xff << (8 - rest) & 0xff;
            return (b[full] & mask) == (network[full] & mask);
        }
    }
}
