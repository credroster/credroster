package dev.credroster.source;

import io.micronaut.context.annotation.Value;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.List;

/**
 * Checks the addresses organizations supply (sources, issuers, secret stores, SMTP servers, audit streams) before
 * Credroster calls them, with {@link OutboundAddressPolicy}: never link-local or a cloud metadata service, and private or
 * local addresses only when an operator allowed them. Each host name it lets through is recorded in
 * {@link OutboundHosts}, so the same policy applies again when a client resolves the name to connect: a DNS answer that
 * changes between this check and the call is refused there.
 */
@Singleton
public class OutboundUrlGuard {

    private final OutboundAddressPolicy policy;

    @Inject
    public OutboundUrlGuard(@Value("${credroster.sources.allow-private-hosts:false}") boolean allowPrivateHosts,
                            @Value("${credroster.sources.allowed-private-hosts:}") List<String> allowedPrivateHosts) {
        this.policy = new OutboundAddressPolicy(allowPrivateHosts, allowedPrivateHosts);
        OutboundHosts.use(policy);
    }

    /** For tests that build a guard by hand. */
    public OutboundUrlGuard(boolean allowPrivateHosts) {
        this(allowPrivateHosts, List.of());
    }

    /** Whether every private host is allowed, and plain http and unencrypted connections with it (development). */
    public boolean allowsPrivateHosts() {
        return policy.allowsAllPrivate();
    }

    /**
     * Whether an unencrypted connection (plain http, SMTP without TLS, syslog over TCP or UDP) to this host is allowed:
     * in development, or for a host on the private-host allowlist.
     */
    public boolean allowsPlaintextTo(String host) {
        return policy.isAllowedHost(host);
    }

    /** @return the parsed URI, or throws {@link IllegalArgumentException} with a reason safe to show an admin */
    public URI check(String url) {
        URI uri;
        try {
            uri = URI.create(url);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("not a valid URL");
        }
        String scheme = uri.getScheme();
        if (scheme == null || !(scheme.equals("https") || scheme.equals("http"))) {
            throw new IllegalArgumentException("URL must use http or https");
        }
        if (uri.getHost() == null) {
            throw new IllegalArgumentException("URL has no host");
        }
        if (scheme.equals("http") && !policy.isAllowedHost(uri.getHost())) {
            throw new IllegalArgumentException("URL must use https");
        }
        refuseDisallowed(uri.getHost(), "URL points at a refused address");
        return uri;
    }

    /**
     * Checks a bare host name for connections that are not HTTP (an SMTP server, a syslog receiver): the same rule as
     * {@link #check}.
     *
     * @throws IllegalArgumentException with a reason safe to show an admin
     */
    public void checkHost(String host) {
        if (host == null || host.isBlank() || host.contains("/") || host.contains(" ")) {
            throw new IllegalArgumentException("not a valid host name");
        }
        refuseDisallowed(host, "the host is a refused address");
    }

    private void refuseDisallowed(String host, String prefix) {
        String name = host.startsWith("[") && host.endsWith("]") ? host.substring(1, host.length() - 1) : host;
        InetAddress[] addresses;
        try {
            addresses = InetAddress.getAllByName(name);
        } catch (UnknownHostException e) {
            if (policy.allowsAllPrivate()) {
                return; // development and tests: a placeholder host is fine, as it always was
            }
            throw new IllegalArgumentException("host cannot be resolved");
        }
        for (InetAddress address : addresses) {
            String why = policy.refusal(name, address);
            if (why != null) {
                throw new IllegalArgumentException(prefix + ": " + why);
            }
        }
        // From now on every lookup of this name, by whichever client connects, is held to the same policy.
        OutboundHosts.record(name);
    }

    /** Kept for callers and tests that only need to know whether an address is internal. */
    static boolean isInternal(InetAddress a) {
        InetAddress v4 = OutboundAddressPolicy.embeddedIpv4(a);
        return OutboundAddressPolicy.isNever(v4) || OutboundAddressPolicy.isPrivate(v4);
    }
}
