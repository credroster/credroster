package dev.credroster.credential;

public enum Verification {
    /** The source confirmed the scopes match the spec. */
    VERIFIED,
    /** The source cannot confirm scopes; accepted because the spec allows unverified credentials. */
    ATTESTED
}
