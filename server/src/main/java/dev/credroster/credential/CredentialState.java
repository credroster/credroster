package dev.credroster.credential;

public enum CredentialState {
    /** Submitted, not yet validated. */
    PENDING,
    ACTIVE,
    /** Was valid, but a later validation found it no longer matches its spec or account. */
    DEGRADED,
    EXPIRED,
    /** Revoked in Credroster, or rejected as dead by the source. */
    REVOKED,
    /** Failed its first validation; the value was discarded. */
    REJECTED;

    public boolean isTerminal() {
        return this == EXPIRED || this == REVOKED || this == REJECTED;
    }
}
