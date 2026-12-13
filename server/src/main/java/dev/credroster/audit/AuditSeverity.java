package dev.credroster.audit;

import java.util.Locale;

/**
 * How important an audit entry is. The names and codes are syslog's (RFC 5424), so the same value is the syslog
 * severity of a streamed entry and the {@code severity} field of a JSON one. Higher severities ({@code error} and above)
 * are not used: they mean Credroster itself is failing, which belongs in application logs and metrics.
 */
public enum AuditSeverity {
    /** Routine, expected activity: reads, submissions, checks that pass. */
    INFO(6),
    /** Changes to configuration and access, and sensitive reads. */
    NOTICE(5),
    /** Access removed, or something needing attention. */
    WARNING(4);

    private final int syslogCode;

    AuditSeverity(int syslogCode) {
        this.syslogCode = syslogCode;
    }

    public int syslogCode() {
        return syslogCode;
    }

    /** The lower-case name used in exported and streamed records: {@code info}, {@code notice}, {@code warning}. */
    public String label() {
        return name().toLowerCase(Locale.ROOT);
    }

    public boolean atLeast(AuditSeverity other) {
        return syslogCode <= other.syslogCode;
    }
}
