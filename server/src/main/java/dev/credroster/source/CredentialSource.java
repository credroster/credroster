package dev.credroster.source;

import dev.credroster.spec.CredentialSpec;
import dev.credroster.secretstore.SecretValue;

import java.util.List;

/**
 * Adapter for one credential source. Adapters are stateless, never persist secrets and never log values.
 * Operations beyond {@link #inspect} are gated by {@link SourceDescriptor#capabilities()}.
 */
public interface CredentialSource {

    /**
     * Scopes that include narrower ones (parent to children), for a scope picker. Empty when the source's scopes are
     * flat or it has none.
     */
    default java.util.Map<String, java.util.List<String>> scopeGroups() {
        return java.util.Map.of();
    }

    /**
     * Scopes a spec's scope picker suggests, by group label, for a source whose scopes are free-form (its descriptor
     * has no known scopes). A spec may still use others. Empty when there is nothing to suggest.
     */
    default java.util.Map<String, java.util.List<String>> scopeSuggestions() {
        return java.util.Map.of();
    }

    /** Whether {@link #revoke} can work with these settings. */
    default boolean canRevoke(SourceSettings settings) {
        return descriptor().supports(Capability.REVOKE);
    }

    SourceDescriptor descriptor();

    /** Called when an admin saves a spec: are its scopes real for this source, is the source configured? */
    SpecCheck checkSpec(CredentialSpec spec, SourceSettings settings);

    /** What the user should do to produce a compliant credential. */
    List<GuideStep> guide(CredentialSpec spec, SourceSettings settings);

    /** Is this value live, whose is it and what can it do? */
    Inspection inspect(SecretValue value, SourceSettings settings);

    default RevokeResult revoke(SecretValue value, SourceSettings settings) {
        return RevokeResult.unsupported();
    }
}
