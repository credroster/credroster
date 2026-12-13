package dev.credroster.notification;

/** What Credroster notifies about. Channels subscribe to these; the descriptions are shown on the channel form. */
public enum NotificationEvent {
    CREDENTIAL_EXPIRING("A credential expires within 14 days, and again within 3 days"),
    CREDENTIAL_EXPIRED("A credential has expired"),
    CREDENTIAL_DEGRADED("A credential no longer matches its spec or its account"),
    CREDENTIAL_REJECTED("A new value failed its first check"),
    CREDENTIAL_REVOKED_AT_SOURCE("A source refused a credential that used to work"),
    SHARED_SOURCE_ACCOUNT("Two owners hold credentials for the same account at a source"),
    SOURCE_ADDRESS_CHANGED("A source's address changed: people's credentials for it are not checked until they confirm"),
    EXCHANGE_TOKEN_EXPIRING("An exchange token expires within 14 days, and again within 3 days"),
    ADMIN_API_KEY_EXPIRING("An admin API key expires within 14 days, and again within 3 days"),
    OFFBOARDING_FINISHED("Someone was offboarded, by an admin or by the identity provider"),
    LEAK_REPORTED("A value reported as leaked matched a credential or a token"),
    ACCESS_REVIEW_STARTED("An access review started"),
    ACCESS_REVIEW_CLOSED("An access review closed, with what was revoked and flagged"),
    AUDIT_STREAM_FAILING("An audit stream to a SIEM has been failing for an hour"),
    /** Sent to owners who have not answered yet; not something a channel subscribes to. */
    ACCESS_REVIEW_REMINDER("An access review's deadline is near and some items are unanswered", false),
    /** Raised by Credroster itself when email to an address keeps failing; not something a channel subscribes to. */
    EMAIL_FAILING("Email to an address could not be sent", false);

    private final String description;
    private final boolean subscribable;

    NotificationEvent(String description) {
        this(description, true);
    }

    NotificationEvent(String description, boolean subscribable) {
        this.description = description;
        this.subscribable = subscribable;
    }

    public String description() {
        return description;
    }

    public boolean subscribable() {
        return subscribable;
    }
}
