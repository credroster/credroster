package dev.credroster.audit;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * Every action the audit log records, in one place: its description, its severity, and the fields it records as
 * structured {@code data}. SIEM rules match on these names and fields, so renaming one is a breaking change; add new
 * ones instead. {@link AuditService} refuses a field an action does not declare.
 */
public enum AuditAction {

    // ---- credentials ----
    CREDENTIAL_SUBMITTED("A value was added for a credential", AuditSeverity.INFO, "spec", "specName"),
    CREDENTIAL_VALIDATED("A credential was checked with its source", null, "from", "to", "verdict", "reason"),
    CREDENTIAL_REPLACED("An older value was revoked because a newer one passed its check", AuditSeverity.INFO, "by",
            "reason"),
    CREDENTIAL_REVEALED("A person was shown a credential's value", AuditSeverity.NOTICE),
    CREDENTIAL_DESTINATION_CONFIRMED("A credential's owner agreed to send it to its source's new address",
            AuditSeverity.NOTICE, "source", "hosts"),
    CREDENTIAL_READ("An application, workload or CLI session read a credential's value", AuditSeverity.INFO, "application",
            "via", "team"),
    CREDENTIAL_READ_REFUSED("A known caller was refused a credential: a token outside its specs, a revoked or "
            + "expired token or CLI session, a workload token no trust policy accepts, or a reveal of someone else's "
            + "value", AuditSeverity.WARNING, "application", "via", "spec", "reason"),
    CREDENTIAL_REVOKED("A credential was revoked in Credroster", AuditSeverity.WARNING, "sourceRevocation"),
    CREDENTIAL_RECHECK_REQUESTED("Someone asked for a credential to be checked with its source again now",
            AuditSeverity.INFO, "spec"),

    // ---- exchange tokens and admin API keys ----
    EXCHANGE_TOKEN_CREATED("An exchange token was created", AuditSeverity.INFO, "application", "expiry"),
    EXCHANGE_TOKEN_REVOKED("An exchange token was revoked", AuditSeverity.WARNING, "application"),
    CLI_SESSION_CREATED("A person signed the CLI in with the browser", AuditSeverity.INFO, "client", "expiry"),
    CLI_SESSION_REVOKED("A CLI session was ended", AuditSeverity.INFO, "client"),
    API_KEY_CREATED("An admin API key was created", AuditSeverity.NOTICE, "name", "scope", "expiry"),
    API_KEY_REVOKED("An admin API key was revoked", AuditSeverity.WARNING, "name"),

    // ---- people and identities ----
    ORGANIZATION_CREATED("An organization was created", AuditSeverity.NOTICE, "code"),
    PERSON_ADDED("An admin added a person", AuditSeverity.NOTICE, "email", "admin"),
    USER_PROVISIONED("A person was added on first sign-in or through SCIM", AuditSeverity.NOTICE, "email"),
    USER_ADMIN_CHANGED("A person was made an admin, or stopped being one", AuditSeverity.NOTICE, "admin"),
    USER_RENAMED("A person, identity or team was renamed", AuditSeverity.NOTICE, "name"),
    USER_STATUS_CHANGED("A person, identity or team was deactivated or reactivated", AuditSeverity.NOTICE, "status"),
    IDENTITY_CREATED("An identity was created", AuditSeverity.NOTICE, "name"),
    USER_OFFBOARDED("A person was offboarded", AuditSeverity.WARNING, "credentials", "tokens", "applications",
            "manualRevocations"),
    SCIM_TOKEN_GENERATED("The SCIM token was generated", AuditSeverity.NOTICE),
    SCIM_TOKEN_REVOKED("The SCIM token was revoked", AuditSeverity.WARNING),
    SCIM_USER_LINKED("A person who was already in Credroster was linked to the identity provider over SCIM",
            AuditSeverity.NOTICE, "email", "externalId"),
    SCIM_GROUP_CREATED("The identity provider created a group over SCIM", AuditSeverity.INFO, "name", "members"),
    SCIM_GROUP_UPDATED("The identity provider changed a group over SCIM", AuditSeverity.INFO, "name", "members"),
    SCIM_GROUP_DELETED("The identity provider deleted a group over SCIM", AuditSeverity.INFO, "name"),
    SESSIONS_ENDED("An admin ended a person's browser and CLI sessions", AuditSeverity.WARNING, "browserSessions",
            "cliSessions"),

    // ---- teams ----
    TEAM_SETTINGS_CHANGED("The rule for what makes a team was changed", AuditSeverity.NOTICE, "enabled", "claim",
            "prefix"),
    TEAM_CREATED("A team was created from a value the identity provider sent", AuditSeverity.NOTICE, "team", "value",
            "source"),
    TEAM_SCIM_LINKED("A global admin linked a team to a SCIM group, or it stopped following one (unlinked, or the "
            + "group was deleted)", AuditSeverity.NOTICE, "team", "group", "linked"),
    TEAM_MEMBERSHIP_CHANGED("A person joined or left a team, as the identity provider says", AuditSeverity.INFO, "team",
            "change", "source"),
    TEAM_ADMIN_ASSIGNED("A person was made a team admin", AuditSeverity.NOTICE, "team"),
    TEAM_ADMIN_REMOVED("A person stopped being a team admin", AuditSeverity.NOTICE, "team", "reason"),

    // ---- leaks ----
    LEAK_CHECKED("A value was looked up as leaked", null, "credentialsMatched", "tokenMatched"),

    // ---- specs, sources, issuers, trust policies ----
    SPEC_CREATED("A spec was created", AuditSeverity.NOTICE, "spec", "name"),
    SPEC_UPDATED("A spec was changed", AuditSeverity.NOTICE, "name", "scopes", "allowUnverified", "revokeReplaced"),
    SPEC_RECHECK_STARTED("A spec's scopes or verification rule changed, so its credentials are checked again now",
            AuditSeverity.NOTICE, "name", "credentials"),
    SPEC_DELETED("A spec was deleted", AuditSeverity.NOTICE, "name"),
    SPEC_ARCHIVED("A spec was archived", AuditSeverity.NOTICE, "name"),
    SPEC_UNARCHIVED("A spec was brought back", AuditSeverity.NOTICE, "name"),
    PROVIDER_CONFIG_SAVED("A source's settings were saved", AuditSeverity.NOTICE, "baseUrl", "destinationChanged"),
    API_KEY_PROVIDER_CREATED("An API key source was created", AuditSeverity.NOTICE, "name", "preset"),
    API_KEY_PROVIDER_DELETED("An API key source was deleted", AuditSeverity.NOTICE),
    WORKLOAD_ISSUER_CREATED("An OIDC issuer was configured", AuditSeverity.NOTICE, "name", "family", "url"),
    WORKLOAD_ISSUER_DELETED("An OIDC issuer was removed", AuditSeverity.NOTICE, "name"),
    TRUST_POLICY_CREATED("A workload trust policy was created", AuditSeverity.NOTICE, "name", "issuer", "audience",
            "claims", "maxTokenAgeMinutes", "enabled"),
    TRUST_POLICY_UPDATED("A workload trust policy was changed", AuditSeverity.NOTICE, "name", "issuer", "audience",
            "claims", "maxTokenAgeMinutes", "enabled"),
    TRUST_POLICY_DELETED("A workload trust policy was deleted", AuditSeverity.NOTICE, "name"),

    // ---- settings ----
    PROFILE_SETTINGS_UPDATED("The organization's profile was changed", AuditSeverity.NOTICE, "name", "domain",
            "contactName", "contactEmail"),
    ADMIN_GROUPS_UPDATED("The admin groups were changed", AuditSeverity.NOTICE, "groups"),
    SECRET_STORE_SETTINGS_UPDATED("The secret store was changed", AuditSeverity.NOTICE, "mode", "uri", "mount",
            "settings", "secretsChanged"),
    SECRET_STORE_TESTED("The secret store was tested", AuditSeverity.INFO, "mode", "ok"),
    TOKEN_SETTINGS_UPDATED("Exchange token lifetimes were changed", AuditSeverity.NOTICE, "maxHours",
            "defaultHours"),

    // ---- notifications ----
    NOTIFICATION_SETTINGS_UPDATED("Email settings were changed", AuditSeverity.NOTICE, "emailConfigured", "host",
            "port", "security", "ownerEmails", "passwordChanged"),
    NOTIFICATION_CHANNEL_CREATED("An email channel was added", AuditSeverity.NOTICE, "name", "address", "events",
            "enabled"),
    NOTIFICATION_CHANNEL_UPDATED("An email channel was changed", AuditSeverity.NOTICE, "name", "address", "events",
            "enabled"),
    NOTIFICATION_CHANNEL_DELETED("An email channel was removed", AuditSeverity.NOTICE, "name", "address"),
    ADMIN_NOTICE_DISMISSED("An admin dismissed a notice", AuditSeverity.INFO, "event", "title"),

    // ---- access reviews ----
    ACCESS_REVIEW_STARTED("An access review started", AuditSeverity.NOTICE, "name", "scope", "source", "deadline",
            "deadlineAction", "items"),
    ACCESS_REVIEW_DECIDED("A credential in an access review was confirmed or revoked", null, "review", "spec",
            "decision", "onBehalf", "note"),
    ACCESS_REVIEW_CLOSED("An access review closed", AuditSeverity.NOTICE, "name", "counts"),
    ACCESS_REVIEW_CANCELLED("An access review was cancelled", AuditSeverity.NOTICE, "name"),

    // ---- the audit log itself ----
    AUDIT_EXPORTED("The audit log was exported", AuditSeverity.NOTICE, "format", "from", "to", "filters", "rows"),
    AUDIT_EXPORT_FAILED("An audit log export broke off", AuditSeverity.WARNING, "format", "from", "to", "rows",
            "error"),
    AUDIT_RETENTION_UPDATED("How long the audit log is kept was changed", null, "from", "to"),
    AUDIT_PURGED("Audit entries older than the retention were deleted", AuditSeverity.WARNING, "cutoff", "deleted"),
    AUDIT_STREAM_CREATED("An audit stream to a SIEM was added", AuditSeverity.NOTICE, "name", "kind", "target",
            "enabled"),
    AUDIT_STREAM_UPDATED("An audit stream was changed", AuditSeverity.NOTICE, "name", "kind", "target", "enabled",
            "secretChanged"),
    AUDIT_STREAM_DELETED("An audit stream was removed", AuditSeverity.WARNING, "name", "kind", "target"),
    AUDIT_STREAM_TEST("A test record was sent to an audit stream", AuditSeverity.INFO, "name", "ok");

    private final String description;
    private final Function<Map<String, Object>, AuditSeverity> severity;
    private final AuditSeverity defaultSeverity;
    private final Set<String> fields;

    AuditAction(String description, AuditSeverity severity, String... fields) {
        this.description = description;
        this.defaultSeverity = severity == null ? AuditSeverity.INFO : severity;
        this.severity = severity != null ? data -> severity : null;
        this.fields = Set.copyOf(List.of(fields));
    }

    public String description() {
        return description;
    }

    public Set<String> fields() {
        return fields;
    }

    /** Whether the severity depends on the entry's data rather than on the action alone. */
    public boolean dependsOnData() {
        return severity == null;
    }

    /**
     * How important an entry is, for SIEM triage. Most actions have one severity; a few depend on what happened (a
     * check that degraded a credential is a warning, one that passed is routine).
     */
    public AuditSeverity severity(Map<String, Object> data) {
        if (severity != null) {
            return severity.apply(data);
        }
        Map<String, Object> d = data == null ? Map.of() : data;
        return switch (this) {
            case CREDENTIAL_VALIDATED -> {
                Object to = d.get("to");
                yield "ACTIVE".equals(to) || "PENDING".equals(to) || to == null ? AuditSeverity.INFO
                        : AuditSeverity.WARNING;
            }
            case LEAK_CHECKED -> isZero(d.get("credentialsMatched")) && !Boolean.TRUE.equals(d.get("tokenMatched"))
                    ? AuditSeverity.NOTICE : AuditSeverity.WARNING;
            case ACCESS_REVIEW_DECIDED -> "REVOKED".equals(d.get("decision")) ? AuditSeverity.WARNING
                    : AuditSeverity.INFO;
            case AUDIT_RETENTION_UPDATED -> lowered(d.get("from"), d.get("to")) ? AuditSeverity.WARNING
                    : AuditSeverity.NOTICE;
            default -> defaultSeverity;
        };
    }

    private static boolean isZero(Object value) {
        return value == null || (value instanceof Number n && n.longValue() == 0);
    }

    /** Retention went down: from forever (null) to a number of days, or to fewer days. */
    private static boolean lowered(Object from, Object to) {
        if (!(to instanceof Number toDays)) {
            return false;
        }
        return !(from instanceof Number fromDays) || toDays.longValue() < fromDays.longValue();
    }
}
