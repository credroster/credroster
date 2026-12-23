package dev.credroster.org;

public enum UserType {
    /** Someone who signs in. */
    PERSON,
    /** A service identity: owns credentials, and applications and workloads act as it. Managed by admins. */
    IDENTITY,
    /**
     * A team from the identity provider: owns shared credentials, which its members read and its team admins manage.
     * Who is in it comes from the identity provider (see the {@code team} package).
     */
    TEAM,
    /** An account Credroster keeps for its own automated actors (the identity provider through SCIM). Never shown. */
    SYSTEM
}
