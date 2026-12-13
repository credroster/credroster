package dev.credroster.settings;

import dev.credroster.audit.AuditAction;
import dev.credroster.audit.AuditEvent;
import dev.credroster.audit.AuditService;
import dev.credroster.common.CredrosterException;
import dev.credroster.credential.CredentialRepository;
import dev.credroster.org.Organization;
import dev.credroster.org.OrganizationRepository;
import dev.credroster.org.Principal;
import dev.credroster.secretstore.InMemorySecretStore;
import dev.credroster.secretstore.PlatformSecrets;
import dev.credroster.secretstore.SecretStoreBackend;
import dev.credroster.secretstore.SecretStoreException;
import dev.credroster.secretstore.SecretStoreRegistry;
import dev.credroster.secretstore.SecretValue;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.transaction.annotation.Transactional;
import jakarta.inject.Singleton;

import java.time.Duration;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * An organization's settings, in sections: profile (name, email domain, contact), admin groups, single sign-on,
 * secret store and exchange tokens. Admin people are managed through {@link dev.credroster.org.OrganizationService}. Ordinary values are
 * columns on the organization. Secrets (a secret store backend's keys and tokens) are written to Credroster's own
 * (platform) secret store and only their path is saved on the organization, so they can be replaced but never read back.
 */
@Singleton
public class OrganizationSettingsService {

    public enum StoreMode {
        /** Credroster's own (platform) secret store. */
        MANAGED,
        /** In memory; development only. */
        MEMORY,
        /** One of the {@link dev.credroster.secretstore.SecretStoreBackend}s (AWS, Azure, Google, Vault...). */
        BACKEND
    }

    /** {@code backend}, {@code settings} and {@code secrets} are for a {@link StoreMode#BACKEND} (a blank secret keeps the stored one). */
    public record SecretStoreInput(StoreMode mode, @Nullable String backend, @Nullable Map<String, String> settings,
                                   @Nullable Map<String, String> secrets) {

        public SecretStoreInput(StoreMode mode) {
            this(mode, null, null, null);
        }
    }

    /** The outcome of a connectivity check against the organization's configured secret store. */
    public record StoreTestResult(boolean ok, String message) {
    }

    private static final Pattern CLAIM = Pattern.compile("[A-Za-z0-9_:./-]{1,100}");
    private static final Pattern DOMAIN = Pattern.compile("([a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z]{2,}");
    private static final Duration MAX_TOKEN_LIFETIME = Duration.ofDays(365);

    private final OrganizationRepository organizations;
    private final CredentialRepository credentials;
    private final PlatformSecrets platform;
    private final SecretStoreRegistry stores;
    private final AuditService audit;

    public OrganizationSettingsService(OrganizationRepository organizations, CredentialRepository credentials,
                                       PlatformSecrets platform, SecretStoreRegistry stores, AuditService audit) {
        this.organizations = organizations;
        this.credentials = credentials;
        this.platform = platform;
        this.stores = stores;
        this.audit = audit;
    }

    // ---- reading ----

    public Organization load(Principal admin) {
        admin.requireAdmin();
        return fresh(admin);
    }

    public StoreMode mode(Organization org) {
        if (InMemorySecretStore.TYPE.equals(org.secretStoreType())) {
            return StoreMode.MEMORY;
        }
        if (stores.usesBackend(org)) {
            return StoreMode.BACKEND;
        }
        return StoreMode.MANAGED;
    }

    public Set<StoreMode> availableModes() {
        Set<StoreMode> modes = new LinkedHashSet<>(Set.of(StoreMode.MANAGED));
        if (stores.memoryAvailable()) {
            modes.add(StoreMode.MEMORY);
        }
        return modes;
    }

    /** Why the secret store cannot be changed right now, or empty. */
    public Optional<String> lockedReason(Organization org) {
        long held = credentials.countByOrganizationIdAndValueReferenceIsNotNull(org.id());
        if (held == 0) {
            return Optional.empty();
        }
        return Optional.of(held + (held == 1 ? " credential holds its value" : " credentials hold their values")
                + " in the current secret store. Moving values between stores is not supported yet: revoke them first.");
    }

    // ---- profile ----

    public record ProfileInput(@Nullable String name, @Nullable String domain, @Nullable String contactName,
                               @Nullable String contactEmail) {
    }

    @Transactional
    public Organization saveProfile(Principal admin, ProfileInput in) {
        admin.requireAdmin();
        Organization org = fresh(admin);
        String name = blankToNull(in.name());
        if (name == null) {
            throw CredrosterException.invalid("The organization needs a name.");
        }
        if (name.length() > 100 || name.chars().anyMatch(Character::isISOControl)) {
            throw CredrosterException.invalid("The name must be at most 100 characters.");
        }
        String domain = domain(in.domain());
        String contactName = blankToNull(in.contactName());
        if (contactName != null && (contactName.length() > 100 || contactName.chars().anyMatch(Character::isISOControl))) {
            throw CredrosterException.invalid("The contact name must be at most 100 characters.");
        }
        String contactEmail = blankToNull(in.contactEmail());
        if (contactEmail != null) {
            if (!dev.credroster.org.Identity.isEmail(contactEmail) || contactEmail.length() > 254) {
                throw CredrosterException.invalid("The contact email is not a valid email address.");
            }
            contactEmail = contactEmail.trim();
        }
        Organization saved = organizations.update(org.withProfile(name, domain, contactName, contactEmail));
        audit.record(AuditEvent.of(org.id(), AuditAction.PROFILE_SETTINGS_UPDATED).actor(admin.user().id())
                .target("organization", org.id()).with("name", name).with("domain", domain)
                .with("contactName", contactName).with("contactEmail", contactEmail)
                .detail("name=" + name + " domain=" + (domain == null ? "any" : domain) + " contact="
                        + (contactName == null ? "" : contactName) + " <" + (contactEmail == null ? "" : contactEmail)
                        + ">"));
        return saved;
    }

    // ---- admin groups ----

    @Transactional
    public Organization saveAdminGroups(Principal admin, @Nullable java.util.List<String> groups) {
        admin.requireAdmin();
        Organization org = fresh(admin);
        Set<String> cleaned = new LinkedHashSet<>();
        if (groups != null) {
            for (String group : groups) {
                String g = blankToNull(group);
                if (g == null) {
                    continue;
                }
                if (g.length() > 200 || g.contains(",") || g.chars().anyMatch(Character::isISOControl)) {
                    throw CredrosterException.invalid("\"" + g + "\" is not a valid group name (no commas, at most 200 characters).");
                }
                cleaned.add(g);
            }
        }
        Organization saved = organizations.update(org.withAdminGroups(cleaned));
        audit.record(AuditEvent.of(org.id(), AuditAction.ADMIN_GROUPS_UPDATED).actor(admin.user().id())
                .target("organization", org.id()).with("groups", java.util.List.copyOf(cleaned))
                .detail(String.join(",", cleaned)));
        return saved;
    }

    // ---- secret store ----

    @Transactional
    public Organization saveSecretStore(Principal admin, SecretStoreInput in) {
        admin.requireAdmin();
        Organization org = fresh(admin);
        StoreMode current = mode(org);
        StoreMode target = in.mode() == null ? StoreMode.MANAGED : in.mode();
        if (target == StoreMode.BACKEND) {
            return saveBackend(admin, org, current, in);
        }
        if (!availableModes().contains(target)) {
            throw CredrosterException.invalid("The in-memory secret store is only available in development.");
        }

        if (target == current) {
            return org;
        }
        lockedReason(org).ifPresent(reason -> {
            throw CredrosterException.conflict("The secret store cannot be changed: " + reason);
        });
        if (target == StoreMode.MANAGED) {
            try {
                stores.verifyManaged(org.id());
            } catch (SecretStoreException e) {
                throw CredrosterException.invalid("Could not use that secret store: " + e.getMessage() + ".");
            }
        }

        String type = target == StoreMode.MEMORY ? InMemorySecretStore.TYPE : SecretStoreRegistry.PLATFORM_TYPE;
        Organization saved = organizations.update(org.withSecretStore(type, null));
        if (current == StoreMode.BACKEND && org.secretStoreConfigRef() != null) {
            try {
                platform.delete(org.secretStoreConfigRef());
            } catch (SecretStoreException ignored) {
                // The reference is gone from the organization; a leftover secret is harmless and can be cleaned later.
            }
        }
        audit.record(AuditEvent.of(org.id(), AuditAction.SECRET_STORE_SETTINGS_UPDATED).actor(admin.user().id())
                .target("organization", org.id()).with("mode", String.valueOf(target)).with("secretsChanged", false)
                .detail("mode=" + target));
        return saved;
    }

    /** Saves a backend store: checks required fields, keeps stored secrets left blank, verifies, then saves. */
    private Organization saveBackend(Principal admin, Organization org, StoreMode current, SecretStoreInput in) {
        SecretStoreBackend backend = stores.backend(in.backend())
                .orElseThrow(() -> CredrosterException.invalid("Choose a secret store."));
        boolean sameBackend = current == StoreMode.BACKEND && backend.type().equals(org.secretStoreType());
        Map<String, String> settings = new java.util.LinkedHashMap<>();
        Map<String, String> secrets = new java.util.LinkedHashMap<>(sameBackend ? stores.secretsOf(org) : Map.of());
        boolean secretChanged = false;
        for (SecretStoreBackend.Field field : backend.fields()) {
            String given = field.secret() ? (in.secrets() == null ? null : in.secrets().get(field.name()))
                    : (in.settings() == null ? null : in.settings().get(field.name()));
            String value = blankToNull(given);
            if (!field.options().isEmpty() && value != null && !field.options().contains(value)) {
                throw CredrosterException.invalid(field.label() + " must be one of " + field.options() + ".");
            }
            if (field.secret()) {
                if (value != null) {
                    secrets.put(field.name(), value);
                    secretChanged = true;
                }
            } else if (value != null) {
                settings.put(field.name(), value);
            } else if (field.defaultValue() != null) {
                settings.put(field.name(), field.defaultValue());
            }
        }
        for (SecretStoreBackend.Field field : backend.fields()) {
            boolean present = field.secret() ? secrets.get(field.name()) != null : settings.get(field.name()) != null;
            if (field.required() && !present && field.appliesTo(settings)) {
                throw CredrosterException.invalid(field.label() + " is required.");
            }
        }
        boolean changes = !sameBackend || secretChanged || !settings.equals(stores.settingsOf(org.id()));
        if (!changes) {
            return org;
        }
        lockedReason(org).ifPresent(reason -> {
            throw CredrosterException.conflict("The secret store cannot be changed: " + reason);
        });
        try {
            stores.verifyBackend(backend, new SecretStoreBackend.Config(org.id(), settings, secrets));
        } catch (SecretStoreException e) {
            throw CredrosterException.invalid("Could not use that secret store: " + e.getMessage() + ".");
        }
        String ref = null;
        if (!secrets.isEmpty()) {
            ref = configPath(org, "secret-store-secrets");
            platform.put(ref, SecretValue.of(stores.writeSecrets(secrets)));
        }
        stores.saveSettings(org.id(), settings);
        String previousRef = org.secretStoreConfigRef();
        Organization saved = organizations.update(org.withSecretStore(backend.type(), ref));
        if (previousRef != null && !previousRef.equals(ref)) {
            try {
                platform.delete(previousRef);
            } catch (SecretStoreException ignored) {
                // The reference is gone from the organization; a leftover secret is harmless and can be cleaned later.
            }
        }
        audit.record(AuditEvent.of(org.id(), AuditAction.SECRET_STORE_SETTINGS_UPDATED).actor(admin.user().id())
                .target("organization", org.id()).with("mode", backend.type()).with("settings", settings)
                .with("secretsChanged", secretChanged)
                .detail("mode=" + backend.type() + " settings=" + settings + " secretsChanged=" + secretChanged));
        return saved;
    }

    /**
     * Checks that the organization's currently configured secret store is reachable and usable, by writing, reading
     * back and deleting a probe value. Connectivity failures come back as {@code ok=false} with the reason rather than
     * as an error, so the admin sees the outcome of the check either way.
     */
    @Transactional
    public StoreTestResult testSecretStore(Principal admin) {
        admin.requireAdmin();
        Organization org = fresh(admin);
        StoreMode mode = mode(org);
        try {
            switch (mode) {
                case MANAGED -> stores.verifyManaged(org.id());
                case BACKEND -> {
                    SecretStoreBackend backend = stores.backend(org.secretStoreType()).orElseThrow(() ->
                            new SecretStoreException("the configured secret store is no longer available"));
                    stores.verifyBackend(backend, new SecretStoreBackend.Config(org.id(), stores.settingsOf(org.id()),
                            stores.secretsOf(org)));
                }
                case MEMORY -> {
                    // The in-memory store lives in this process; there is nothing to reach.
                }
            }
        } catch (SecretStoreException e) {
            audit.record(AuditEvent.of(org.id(), AuditAction.SECRET_STORE_TESTED).actor(admin.user().id())
                    .target("organization", org.id()).with("mode", String.valueOf(mode)).with("ok", false)
                    .detail("mode=" + mode + " ok=false"));
            return new StoreTestResult(false, e.getMessage());
        }
        audit.record(AuditEvent.of(org.id(), AuditAction.SECRET_STORE_TESTED).actor(admin.user().id())
                .target("organization", org.id()).with("mode", String.valueOf(mode)).with("ok", true)
                .detail("mode=" + mode + " ok=true"));
        return new StoreTestResult(true,
                "Credroster wrote, read back and deleted a test value in the secret store.");
    }

    // ---- exchange tokens ----

    @Transactional
    public Organization saveTokens(Principal admin, long maxHours, long defaultHours) {
        admin.requireAdmin();
        Organization org = fresh(admin);
        Duration max = Duration.ofHours(maxHours);
        Duration def = Duration.ofHours(defaultHours);
        if (maxHours < 1 || max.compareTo(MAX_TOKEN_LIFETIME) > 0) {
            throw CredrosterException.invalid("The maximum lifetime must be between 1 hour and "
                    + MAX_TOKEN_LIFETIME.toHours() + " hours.");
        }
        if (defaultHours < 1 || def.compareTo(max) > 0) {
            throw CredrosterException.invalid("The default lifetime must be at least 1 hour and no more than the maximum.");
        }
        // Lowering the maximum only affects tokens created afterwards; existing tokens keep their expiry.
        Organization saved = organizations.update(org.withTokenSettings(max, def));
        audit.record(AuditEvent.of(org.id(), AuditAction.TOKEN_SETTINGS_UPDATED).actor(admin.user().id())
                .target("organization", org.id()).with("maxHours", max.toHours()).with("defaultHours", def.toHours())
                .detail("max=" + max + " default=" + def));
        return saved;
    }

    // ---- helpers ----

    private Organization fresh(Principal admin) {
        return organizations.findById(admin.org().id()).orElseThrow(() -> CredrosterException.notFound("organization"));
    }

    private static String configPath(Organization org, String name) {
        return "orgs/" + org.id() + "/config/" + name;
    }

    private static String blankToNull(@Nullable String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static String scopes(@Nullable String value) {
        if (blankToNull(value) == null) {
            return Organization.DEFAULT_SCOPES;
        }
        Set<String> scopes = new LinkedHashSet<>(Arrays.asList(value.trim().split("[\\s,]+")));
        scopes.removeIf(String::isEmpty);
        if (!scopes.contains("openid")) {
            throw CredrosterException.invalid("The scopes must include openid.");
        }
        if (scopes.stream().anyMatch(s -> !s.matches("[\\x21\\x23-\\x5B\\x5D-\\x7E]+"))) {
            throw CredrosterException.invalid("A scope contains characters that are not allowed.");
        }
        return String.join(" ", scopes);
    }

    private static String claim(@Nullable String value, String fallback, String label) {
        String claim = blankToNull(value) == null ? fallback : value.trim();
        if (!CLAIM.matcher(claim).matches()) {
            throw CredrosterException.invalid("The " + label + " name is not valid.");
        }
        return claim;
    }

    private static String domain(@Nullable String value) {
        String domain = blankToNull(value);
        if (domain == null) {
            return null;
        }
        domain = domain.toLowerCase(Locale.ROOT);
        if (domain.startsWith("@")) {
            domain = domain.substring(1);
        }
        if (!DOMAIN.matcher(domain).matches()) {
            throw CredrosterException.invalid("The email domain must look like example.com.");
        }
        return domain;
    }

    private static String adminRole(@Nullable String value) {
        String role = blankToNull(value);
        if (role != null && (role.length() > 200 || role.chars().anyMatch(Character::isISOControl))) {
            throw CredrosterException.invalid("The admin role is not valid.");
        }
        return role;
    }
}
