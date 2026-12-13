package dev.credroster.source;

public enum Liveness {
    LIVE,
    /** Revoked, expired or otherwise rejected by the source. */
    DEAD,
    /** The source could not be asked, or gave an unusable answer. Never a reason to change a credential's state. */
    UNKNOWN
}
