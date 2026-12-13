package dev.credroster.org;

public enum UserType {
    /** Someone who signs in. */
    PERSON,
    /** A service identity: owns credentials, and applications and workloads act as it. Managed by admins. */
    IDENTITY,
    /** An account Credroster keeps for its own automated actors (the identity provider through SCIM). Never shown. */
    SYSTEM
}
