package dev.credroster.notification;

/** How the connection to the SMTP server is protected. */
public enum SmtpSecurity {
    /** Plain connection upgraded with STARTTLS, which is required (usually port 587). */
    STARTTLS,
    /** TLS from the start (usually port 465). */
    TLS,
    /** No encryption: only allowed where private hosts are (development, a relay on the same host). */
    NONE
}
