package dev.credroster.source;

public enum Capability {
    /** The guide can link to a source page with scopes prefilled. */
    GUIDED_DEEPLINK,
    /** The source reports which scopes a token has. */
    INTROSPECT_SCOPES,
    /** The source reports when a token expires. */
    READ_EXPIRY,
    /** Credroster can revoke a token at the source. */
    REVOKE
}
