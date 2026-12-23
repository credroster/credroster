package dev.credroster.web.api;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.serde.annotation.Serdeable;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Request and response bodies of the browser API ({@code /api}). Timestamps are ISO-8601 instants. */
public final class ApiDtos {

    private ApiDtos() {
    }

    // ---- session ----

    @Serdeable
    public record UserInfo(String name, String email) {
    }

    @Serdeable
    public record Session(boolean authenticated, @Nullable UserInfo user, String oidcLoginPath) {
    }

    // ---- inside the organization ----

    @Serdeable
    /**
     * Who the page acts as. {@code kind} is IDENTITY or TEAM; {@code canManage} says whether the signed-in person may add,
     * rotate and revoke its values (a team's members only read them).
     */
    public record ActingAs(String id, String name, String kind, boolean canManage) {
    }

    /** A team the signed-in person is in, for the navigation and the credentials page. */
    @Serdeable
    public record ContextTeam(String id, String key, String name, boolean teamAdmin) {
    }

    @Serdeable
    public record Context(String orgName, String orgCode, String userName, boolean admin,
                          @Nullable ActingAs acting, @Nullable String contactName,
                          @Nullable String contactEmail,
                          /** Admin notices waiting to be looked at, for the banner; always 0 for people who are not admins. */
                          long openNotices,
                          /** This build's version, and where its source is (see credroster.source-url). */
                          String version, String sourceUrl,
                          /** The teams the person is in, as the identity provider says for this session. */
                          List<ContextTeam> teams) {
    }

    @Serdeable
    public record CredentialDto(String id, String specId, String specName, String source, String state,
                                @Nullable String reason, @Nullable String verification,
                                @Nullable String sourceSubject, @Nullable Instant lastValidatedAt,
                                @Nullable Instant expiry, boolean pending, boolean revealable, boolean revocable,
                                Instant createdAt, boolean replaced, @Nullable String sourceRevocation,
                                /** The access review that flagged this value (nobody answered for it), if any. */
                                @Nullable String flaggedIn,
                                /**
                                 * Its source's address changed since the value was added, so Credroster does not send
                                 * the value there until the owner confirms; {@code destinationHosts} is the new one.
                                 */
                                boolean destinationHeld, List<String> destinationHosts,
                                /** A check with the source is running or about to (within seconds). */
                                boolean checking,
                                /**
                                 * It can be checked again by hand: it still holds a value and is not held back. Who
                                 * may ask is checked on the request (the owner, an admin, a team's admins).
                                 */
                                boolean recheckable) {
    }

    /**
     * Something that reads a spec. {@code kind} is TOKEN (an application with an exchange token; {@code id} is the token,
     * with an expiry) or WORKLOAD (workloads let in by a trust policy; {@code id} is the policy, status ACTIVE or DISABLED,
     * no expiry).
     */
    @Serdeable
    public record DependentDto(String id, String kind, String application, String status, @Nullable Instant expiry,
                               @Nullable Instant lastReadAt, long recentReads) {
    }

    /** The applications reading one spec's credential. */
    @Serdeable
    public record SpecUsageDto(String specId, String specName, String specKey, String source,
                               @Nullable CurrentCredentialDto current, List<DependentDto> dependents) {
    }

    @Serdeable
    public record CurrentCredentialDto(String id, String state, @Nullable String sourceSubject,
                                       @Nullable Instant expiry) {
    }

    /** What would stop working without a person. */
    @Serdeable
    public record PersonImpactDto(String userId, String name, @Nullable String email, List<SpecUsageDto> specs,
                                  List<String> applications, List<String> sourceAccounts, long activeTokens,
                                  int recentReadDays) {
    }

    /** An offboarding and its report; {@code toRevokeByHand} counts credentials the source could not revoke. */
    @Serdeable
    public record OffboardingDto(String id, String userId, Instant startedAt,
                                 dev.credroster.offboarding.OffboardingReport report, int toRevokeByHand) {
    }

    /** SCIM provisioning: whether a token exists, since when, and the path identity providers call. */
    @Serdeable
    public record ScimDto(boolean configured, @Nullable Instant createdAt, String path) {
    }

    /** A new SCIM token; the value is shown once. */
    @Serdeable
    public record ScimTokenDto(String token, String path) {
    }

    /** An admin API key, as shown in the list. Never includes the value (only a hash is stored). */
    @Serdeable
    public record ApiKeyDto(String id, String name, @Nullable String createdBy, Instant createdAt,
                            Instant expiresAt, @Nullable Instant lastUsedAt, String status,
                            /** admin, or audit:read (reads the audit log and reports only). */
                            String scope) {
    }

    /** Create an admin API key: a name and a required future expiry. */
    @Serdeable
    public record CreateApiKeyRequest(String name, @Nullable Instant expiresAt, @Nullable String scope) {
    }

    /** A newly created admin API key: its row, plus the value, which is shown once. */
    @Serdeable
    public record CreatedApiKeyDto(ApiKeyDto key, String value) {
    }

    @Serdeable
    public record LeakRequest(@Nullable String value) {
    }

    /** What a leaked value is: credentials (any state) and/or an exchange token. */
    @Serdeable
    public record LeakReportDto(List<LeakCredentialDto> credentials, @Nullable LeakTokenDto token) {
    }

    @Serdeable
    public record LeakCredentialDto(String credentialId, String state, @Nullable String reason, String specName,
                                    String specKey, String source, @Nullable String sourceSubject,
                                    String ownerId, String ownerName, @Nullable String ownerEmail,
                                    boolean ownerIdentity, boolean ownerActive, boolean revocable,
                                    List<DependentDto> dependents) {
    }

    @Serdeable
    public record LeakTokenDto(String tokenId, String application, String status, String ownerId,
                               String ownerName) {
    }

    @Serdeable
    public record SubmitCredentialRequest(String specId, String value, @Nullable String as) {
    }

    @Serdeable
    public record RevealedValue(String value) {
    }

    @Serdeable
    public record SpecDto(String id, String name, String key, String source, @Nullable String description,
                          @Nullable String instructions, List<String> scopes, boolean allowUnverified,
                          boolean revokeReplaced, @Nullable Instant archivedAt) {
    }

    @Serdeable
    public record GuideStepDto(String kind, String text, @Nullable String url) {
    }

    @Serdeable
    public record GuideDto(SpecDto spec, List<GuideStepDto> steps) {
    }

    @Serdeable
    public record CreateSpecRequest(String name, @Nullable String key, String source, @Nullable String description,
                                    @Nullable String instructions, @Nullable List<String> scopes,
                                    boolean allowUnverified, @Nullable Boolean revokeReplaced) {
    }

    @Serdeable
    public record TokenDto(String id, String application, List<String> specs, Instant expiry, String status,
                           @Nullable Instant lastUsedAt, boolean active) {
    }

    @Serdeable
    public record CreateTokenRequest(String application, Set<String> specIds, long hours, @Nullable String as) {
    }

    @Serdeable
    public record CreatedToken(TokenDto token, String value) {
    }

    @Serdeable
    public record TokensDto(List<TokenDto> tokens, long maxHours, long defaultHours) {
    }

    // ---- administration ----

    /** {@code kind}: {@code builtin} (GitHub, the generic API key) or {@code apikey} (a named API key source). */
    @Serdeable
    public record SourceDto(String id, String name, String kind, @Nullable String baseUrl,
                              Map<String, String> settings, ScopesDto scopes, boolean revokes) {
    }

    /**
     * Whether specs for a source have scopes, and which. {@code groups}: a parent scope ({@code null} for scopes that
     * stand alone) with the scopes it includes. Empty groups with {@code checked} true mean free-form scopes.
     */
    @Serdeable
    public record ScopesDto(boolean checked, List<ScopeGroupDto> groups) {
    }

    @Serdeable
    public record ScopeGroupDto(@Nullable String parent, List<String> scopes) {
    }

    @Serdeable
    public record ApiKeyPresetDto(String id, String name, Map<String, String> settings, String note) {
    }

    @Serdeable
    public record CreateApiKeySourceRequest(@Nullable String key, @Nullable String name, @Nullable String preset) {
    }

    @Serdeable
    public record SaveSourceRequest(@Nullable String baseUrl, @Nullable Map<String, String> settings) {
    }

    @Serdeable
    public record UserDto(String id, String name, @Nullable String email, String type, String status, boolean active,
                          boolean identity, boolean admin, boolean you) {
    }

    @Serdeable
    public record AddPersonRequest(String email, @Nullable String name, boolean admin) {
    }

    @Serdeable
    public record NameRequest(String name) {
    }

    @Serdeable
    public record StatusRequest(String status) {
    }

    @Serdeable
    public record AdminRequest(boolean admin) {
    }

    /** Secrets are never returned: a "set" flag says whether one is stored. */

    /**
     * {@code mode}: MANAGED (the platform store), MEMORY, or a backend's type (e.g. {@code aws}). For a backend,
     * {@code settings} are its saved settings and {@code secretsSet} names the secrets stored (never their values).
     */
    @Serdeable
    public record SecretStoreDto(String mode, List<String> availableModes, boolean locked, @Nullable String lockedReason,
                                 List<StoreBackendDto> backends, Map<String, String> settings,
                                 List<String> secretsSet) {
    }

    @Serdeable
    public record StoreBackendDto(String type, String name, List<StoreFieldDto> fields) {
    }

    @Serdeable
    public record StoreFieldDto(String name, String label, boolean required, boolean secret,
                                @Nullable String description, @Nullable String placeholder, List<String> options,
                                @Nullable String defaultValue, @Nullable String onlyWhen) {
    }

    /** The outcome of a "test connectivity" check against the configured secret store. */
    @Serdeable
    public record SecretStoreTestDto(boolean ok, String message) {
    }

    @Serdeable
    public record TokenSettingsDto(long maxHours, long defaultHours) {
    }

    @Serdeable
    public record ProfileDto(String name, @Nullable String domain, @Nullable String contactName,
                             @Nullable String contactEmail) {
    }

    /** An admin person: flagged admin in Credroster, or a bootstrap admin from configuration (not removable here). */
    @Serdeable
    public record AdminPersonDto(@Nullable String id, String name, String email, boolean bootstrap) {
    }

    /** {@code groups} are stored and edited on the Settings page; {@code configuredGroups} come from configuration. */
    @Serdeable
    public record AdminsDto(List<String> groups, List<String> configuredGroups, List<AdminPersonDto> people) {
    }

    @Serdeable
    public record SettingsDto(String orgName, String orgCode, ProfileDto profile, AdminsDto admins,
                              SecretStoreDto secretStore, TokenSettingsDto tokens) {
    }

    @Serdeable
    public record SaveProfileRequest(@Nullable String name, @Nullable String domain, @Nullable String contactName,
                                     @Nullable String contactEmail) {
    }

    @Serdeable
    public record SaveAdminGroupsRequest(@Nullable List<String> groups) {
    }

    @Serdeable
    public record AddAdminRequest(@Nullable String email) {
    }

    @Serdeable
    public record UpdateSpecRequest(String name, @Nullable String description, @Nullable String instructions,
                                    @Nullable List<String> scopes, boolean allowUnverified,
                                    @Nullable Boolean revokeReplaced) {
    }


    @Serdeable
    public record SaveSecretStoreRequest(String mode, @Nullable Map<String, String> settings,
                                         @Nullable Map<String, String> secrets) {
    }

    @Serdeable
    public record SaveTokenSettingsRequest(long maxHours, long defaultHours) {
    }

}
