package dev.credroster.source;

import java.util.Set;

/**
 * Static metadata about a source.
 *
 * @param knownScopes the scopes a spec may use; empty means scopes are free-form and not checked
 */
public record SourceDescriptor(String id, String displayName, CredentialKind kind, Set<Capability> capabilities,
                                 Set<String> knownScopes) {

    public boolean supports(Capability capability) {
        return capabilities.contains(capability);
    }
}
