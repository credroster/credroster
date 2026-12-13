package dev.credroster.source;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The host names organizations supplied (sources, issuers, stores, SMTP servers, audit streams), and the policy for
 * them. {@link OutboundUrlGuard} records each name it lets through; {@link OutboundResolverProvider} then applies the
 * policy every time the JVM resolves one of them, whichever client connects (Netty, java.net.http, a raw socket, Jakarta
 * Mail, an SDK). So a name that resolved to a public address when it was checked and to an internal one when the client
 * connects (DNS rebinding) is refused at the connection. Credroster's own hosts (its database, identity provider, platform
 * store, cloud metadata for its own identity) are never recorded and resolve as usual.
 */
public final class OutboundHosts {

    private static final Set<String> SUPPLIED = ConcurrentHashMap.newKeySet();
    private static volatile OutboundAddressPolicy policy = OutboundAddressPolicy.strict();

    private OutboundHosts() {
    }

    static void use(OutboundAddressPolicy current) {
        policy = current;
    }

    static void record(String host) {
        SUPPLIED.add(host.toLowerCase(Locale.ROOT));
    }

    static boolean isSupplied(String host) {
        return host != null && SUPPLIED.contains(host.toLowerCase(Locale.ROOT));
    }

    /** Called by the resolver: refuses a supplied name whose addresses the policy does not allow. */
    static void checkResolved(String host, List<InetAddress> addresses) throws UnknownHostException {
        if (!isSupplied(host)) {
            return;
        }
        for (InetAddress a : addresses) {
            String why = policy.refusal(host, a);
            if (why != null) {
                throw new UnknownHostException(host + ": refused by Credroster's outbound policy (" + why + ")");
            }
        }
    }
}
