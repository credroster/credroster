package dev.credroster.source;

import java.util.List;
import java.util.UUID;

/**
 * A source's destination changed (see {@link SourceDestination}): published by {@link SourceConfigService#save} so the
 * owners of credentials held back by the change can be told, without the source package depending on credentials.
 *
 * @param destination the new destination fingerprint
 * @param hosts       the hosts values now go to; empty for the source's built-in address
 */
public record SourceDestinationChanged(UUID organizationId, String source, String displayName, String destination,
                                       List<String> hosts) {
}
