package dev.credroster.org;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.data.annotation.Id;
import io.micronaut.data.annotation.MappedEntity;

import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * An organization and its settings. Secrets are never held here: they live in Credroster's own (platform) secret store,
 * and the {@code ...Ref} fields are the paths to them.
 */
@MappedEntity("organization")
public record Organization(
        @Id UUID id,
        String name,
        String code,
        @Nullable String domain,
        @Nullable String adminRoleName,
        String secretStoreType,
        @Nullable String secretStoreConfigRef,
        long exchangeTokenMaxExpirySeconds,
        Instant createdAt,
        boolean ssoEnabled,
        @Nullable String ssoIssuer,
        @Nullable String ssoClientId,
        @Nullable String ssoClientSecretRef,
        String ssoScopes,
        String ssoEmailClaim,
        String ssoNameClaim,
        String ssoRolesClaim,
        long exchangeTokenDefaultExpirySeconds,
        @Nullable String contactName,
        @Nullable String contactEmail) {

    public static final String DEFAULT_SCOPES = "openid email profile";
    public static final String DEFAULT_EMAIL_CLAIM = "email";
    public static final String DEFAULT_NAME_CLAIM = "name";
    public static final String DEFAULT_ROLES_CLAIM = "roles";
    public static final Duration DEFAULT_TOKEN_MAX = Duration.ofDays(30);
    public static final Duration DEFAULT_TOKEN_DEFAULT = Duration.ofDays(1);

    public static Organization create(UUID id, String name, String code, @Nullable String domain,
                                      @Nullable String adminRoleName, String secretStoreType, Instant now) {
        return new Organization(id, name, code, domain, adminRoleName, secretStoreType, null,
                DEFAULT_TOKEN_MAX.toSeconds(), now, false, null, null, null, DEFAULT_SCOPES, DEFAULT_EMAIL_CLAIM,
                DEFAULT_NAME_CLAIM, DEFAULT_ROLES_CLAIM, DEFAULT_TOKEN_DEFAULT.toSeconds(), null, null);
    }

    public Duration exchangeTokenMaxExpiry() {
        return Duration.ofSeconds(exchangeTokenMaxExpirySeconds);
    }

    public Duration exchangeTokenDefaultExpiry() {
        return Duration.ofSeconds(exchangeTokenDefaultExpirySeconds);
    }

    /** The admin groups: identity provider groups or roles, any of which makes someone an admin. */
    public Set<String> adminGroups() {
        return parseGroups(adminRoleName);
    }

    public static Set<String> parseGroups(@Nullable String value) {
        if (value == null || value.isBlank()) {
            return Set.of();
        }
        return Arrays.stream(value.split(",")).map(String::trim).filter(g -> !g.isEmpty())
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    /** Name, email domain and contact, as edited on the Settings page. */
    public Organization withProfile(String newName, @Nullable String newDomain, @Nullable String newContactName,
                                    @Nullable String newContactEmail) {
        return new Organization(id, newName, code, newDomain, adminRoleName, secretStoreType, secretStoreConfigRef,
                exchangeTokenMaxExpirySeconds, createdAt, ssoEnabled, ssoIssuer, ssoClientId, ssoClientSecretRef,
                ssoScopes, ssoEmailClaim, ssoNameClaim, ssoRolesClaim, exchangeTokenDefaultExpirySeconds,
                newContactName, newContactEmail);
    }

    public Organization withAdminGroups(Set<String> groups) {
        return new Organization(id, name, code, domain, groups.isEmpty() ? null : String.join(",", groups),
                secretStoreType, secretStoreConfigRef, exchangeTokenMaxExpirySeconds, createdAt, ssoEnabled, ssoIssuer,
                ssoClientId, ssoClientSecretRef, ssoScopes, ssoEmailClaim, ssoNameClaim, ssoRolesClaim,
                exchangeTokenDefaultExpirySeconds, contactName, contactEmail);
    }

    public Organization withSecretStore(String type, @Nullable String configRef) {
        return new Organization(id, name, code, domain, adminRoleName, type, configRef,
                exchangeTokenMaxExpirySeconds, createdAt, ssoEnabled, ssoIssuer, ssoClientId, ssoClientSecretRef,
                ssoScopes, ssoEmailClaim, ssoNameClaim, ssoRolesClaim, exchangeTokenDefaultExpirySeconds, contactName,
                contactEmail);
    }

    public Organization withTokenSettings(Duration max, Duration defaultExpiry) {
        return new Organization(id, name, code, domain, adminRoleName, secretStoreType, secretStoreConfigRef,
                max.toSeconds(), createdAt, ssoEnabled, ssoIssuer, ssoClientId, ssoClientSecretRef, ssoScopes,
                ssoEmailClaim, ssoNameClaim, ssoRolesClaim, defaultExpiry.toSeconds(), contactName, contactEmail);
    }
}
