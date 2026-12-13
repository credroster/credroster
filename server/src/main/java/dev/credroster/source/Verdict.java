package dev.credroster.source;

public enum Verdict {
    /** Live, and the granted scopes exactly match the spec. */
    VERIFIED,
    /** Live, but the granted scopes differ from the spec. */
    VIOLATION,
    /** Live, but the source cannot say what the credential may do. */
    UNVERIFIABLE,
    /** The source rejects the credential. */
    DEAD,
    /** The source could not be asked; retry later without changing state. */
    UNKNOWN
}
