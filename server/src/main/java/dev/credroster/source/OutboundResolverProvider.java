package dev.credroster.source;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.net.spi.InetAddressResolver;
import java.net.spi.InetAddressResolverProvider;
import java.util.List;
import java.util.stream.Stream;

/**
 * The JVM's name resolver, with {@link OutboundHosts}' policy applied to the host names organizations supplied.
 * Installed through {@code META-INF/services/java.net.spi.InetAddressResolverProvider}; every other lookup is the
 * built-in resolver's answer, unchanged.
 */
public final class OutboundResolverProvider extends InetAddressResolverProvider {

    @Override
    public InetAddressResolver get(Configuration configuration) {
        return wrap(configuration.builtinResolver());
    }

    /** The policy around another resolver: its answers, refused for a supplied name with a disallowed address. */
    static InetAddressResolver wrap(InetAddressResolver builtin) {
        return new InetAddressResolver() {
            @Override
            public Stream<InetAddress> lookupByName(String host, LookupPolicy lookupPolicy) throws UnknownHostException {
                List<InetAddress> found = builtin.lookupByName(host, lookupPolicy).toList();
                OutboundHosts.checkResolved(host, found);
                return found.stream();
            }

            @Override
            public String lookupByAddress(byte[] address) throws UnknownHostException {
                return builtin.lookupByAddress(address);
            }
        };
    }

    @Override
    public String name() {
        return "credroster-outbound";
    }
}
