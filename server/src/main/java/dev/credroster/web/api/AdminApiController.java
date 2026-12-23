package dev.credroster.web.api;

import dev.credroster.web.api.ApiDtos.StoreFieldDto;
import dev.credroster.web.api.ApiDtos.StoreBackendDto;
import dev.credroster.secretstore.SecretStoreRegistry;
import dev.credroster.web.api.ApiDtos.DependentDto;
import dev.credroster.web.api.ApiDtos.LeakTokenDto;
import dev.credroster.web.api.ApiDtos.LeakCredentialDto;
import dev.credroster.web.api.ApiDtos.LeakReportDto;
import dev.credroster.web.api.ApiDtos.LeakRequest;
import dev.credroster.credential.CredentialState;
import dev.credroster.secretstore.SecretValue;
import dev.credroster.leak.LeakService;
import dev.credroster.web.api.ApiDtos.ScimTokenDto;
import dev.credroster.web.api.ApiDtos.ScimDto;
import dev.credroster.scim.ScimTokenService;
import dev.credroster.scim.ScimToken;
import dev.credroster.adminapi.AdminApiKey;
import dev.credroster.adminapi.AdminApiKeyService;
import dev.credroster.web.api.ApiDtos.ApiKeyDto;
import dev.credroster.web.api.ApiDtos.CreateApiKeyRequest;
import dev.credroster.web.api.ApiDtos.CreatedApiKeyDto;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.http.annotation.QueryValue;
import dev.credroster.web.api.ApiDtos.OffboardingDto;
import dev.credroster.offboarding.OffboardingService;
import dev.credroster.web.api.ApiDtos.PersonImpactDto;
import dev.credroster.exchange.DependencyService;
import dev.credroster.web.api.ApiDtos.ScopesDto;
import dev.credroster.web.api.ApiDtos.ScopeGroupDto;
import dev.credroster.web.api.ApiDtos.SuggestionGroupDto;
import dev.credroster.source.CredentialSource;
import dev.credroster.source.Capability;
import io.micronaut.http.annotation.Delete;
import dev.credroster.web.api.ApiDtos.CreateApiKeySourceRequest;
import dev.credroster.web.api.ApiDtos.ApiKeyPresetDto;
import dev.credroster.source.ApiKeySources;
import dev.credroster.source.ApiKeyPresets;
import dev.credroster.common.CredrosterException;
import dev.credroster.org.Organization;
import dev.credroster.org.DefaultOrganization;
import dev.credroster.org.OrganizationService;
import dev.credroster.org.OrganizationUser;
import dev.credroster.org.Principal;
import dev.credroster.org.UserStatus;
import dev.credroster.org.UserType;
import dev.credroster.source.SourceConfigService;
import dev.credroster.source.SourceDescriptor;
import dev.credroster.source.SourceRegistry;
import dev.credroster.source.SourceSettings;
import dev.credroster.web.api.ApiDtos.AddAdminRequest;
import dev.credroster.web.api.ApiDtos.AddPersonRequest;
import dev.credroster.web.api.ApiDtos.AdminPersonDto;
import dev.credroster.web.api.ApiDtos.AdminsDto;
import dev.credroster.web.api.ApiDtos.ProfileDto;
import dev.credroster.web.api.ApiDtos.SaveAdminGroupsRequest;
import dev.credroster.web.api.ApiDtos.SaveProfileRequest;
import dev.credroster.web.api.ApiDtos.AdminRequest;
import dev.credroster.web.api.ApiDtos.SourceDto;
import dev.credroster.web.api.ApiDtos.SaveSourceRequest;
import dev.credroster.web.api.ApiDtos.SaveSecretStoreRequest;
import dev.credroster.web.api.ApiDtos.SaveTokenSettingsRequest;
import dev.credroster.web.api.ApiDtos.SecretStoreDto;
import dev.credroster.web.api.ApiDtos.SecretStoreTestDto;
import dev.credroster.web.api.ApiDtos.SettingsDto;
import dev.credroster.web.api.ApiDtos.TokenSettingsDto;
import dev.credroster.settings.OrganizationSettingsService;
import dev.credroster.web.api.ApiDtos.StatusRequest;
import dev.credroster.web.api.ApiDtos.UserDto;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.MediaType;
import io.micronaut.http.annotation.Body;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Get;
import io.micronaut.http.annotation.PathVariable;
import io.micronaut.http.annotation.Post;
import io.micronaut.http.annotation.Produces;
import io.micronaut.http.annotation.Put;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.micronaut.security.annotation.Secured;
import io.micronaut.security.authentication.Authentication;
import io.micronaut.security.rules.SecurityRule;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/** Organization administration. Every call requires an admin; the services check again. */
@Controller("/api/admin")
@Produces(MediaType.APPLICATION_JSON)
@Secured(SecurityRule.IS_AUTHENTICATED)
@ExecuteOn(TaskExecutors.BLOCKING)
public class AdminApiController {

    private final ApiSupport api;
    private final SourceRegistry sources;
    private final SourceConfigService sourceConfig;
    private final OrganizationService organizations;
    private final OrganizationSettingsService settings;
    private final DefaultOrganization defaultOrganization;
    private final ApiKeySources apiKeySources;
    private final DependencyService dependencies;
    private final OffboardingService offboardings;
    private final ScimTokenService scimTokens;
    private final AdminApiKeyService apiKeys;
    private final LeakService leaks;
    private final SecretStoreRegistry stores;
    private static final String SCIM_PATH = "/scim/v2";

    public AdminApiController(ApiSupport api, SourceRegistry sources, SourceConfigService sourceConfig,
                              OrganizationService organizations,
                              OrganizationSettingsService settings, DefaultOrganization defaultOrganization,
                              ApiKeySources apiKeySources, DependencyService dependencies,
                              OffboardingService offboardings, ScimTokenService scimTokens,
                              AdminApiKeyService apiKeys, LeakService leaks,
                              SecretStoreRegistry stores) {
        this.settings = settings;
        this.defaultOrganization = defaultOrganization;
        this.apiKeySources = apiKeySources;
        this.dependencies = dependencies;
        this.offboardings = offboardings;
        this.scimTokens = scimTokens;
        this.apiKeys = apiKeys;
        this.leaks = leaks;
        this.stores = stores;
        this.api = api;
        this.sources = sources;
        this.sourceConfig = sourceConfig;
        this.organizations = organizations;
    }

    private Principal admin(HttpRequest<?> request, Authentication authentication) {
        Principal principal = api.principal(request, authentication);
        principal.requireAdmin();
        return principal;
    }

    // ---- sources ----

    /** The built-in sources, then the organization's named API key sources. */
    @Get("/sources")
    public List<SourceDto> sources(HttpRequest<?> request, Authentication authentication) {
        Principal admin = admin(request, authentication);
        List<SourceDto> all = new java.util.ArrayList<>(sources.descriptors().stream()
                .map(d -> toDto(admin, d)).toList());
        apiKeySources.list(admin.org().id()).forEach(c -> all.add(toDto(c)));
        return all;
    }

    @Get("/sources/presets")
    public List<ApiKeyPresetDto> presets(HttpRequest<?> request, Authentication authentication) {
        admin(request, authentication);
        return ApiKeyPresets.all().stream()
                .map(p -> new ApiKeyPresetDto(p.id(), p.name(), p.settings(), p.note())).toList();
    }

    /** Adds a named API key source, from a preset or blank. */
    @Post("/sources/apikey")
    public HttpResponse<SourceDto> createApiKeySource(HttpRequest<?> request, Authentication authentication,
                                                          @Body CreateApiKeySourceRequest body) {
        Principal admin = admin(request, authentication);
        return HttpResponse.created(toDto(apiKeySources.create(admin, body.key(), body.name(), body.preset())));
    }

    @Delete("/sources/{source}")
    public HttpResponse<?> deleteSource(HttpRequest<?> request, Authentication authentication,
                                          @PathVariable String source) {
        apiKeySources.delete(admin(request, authentication), source);
        return HttpResponse.noContent();
    }

    @Put("/sources/{source}")
    public SourceDto saveSource(HttpRequest<?> request, Authentication authentication,
                                    @PathVariable String source, @Body SaveSourceRequest body) {
        Principal admin = admin(request, authentication);
        boolean named = ApiKeySources.isInstance(source);
        if (named && !apiKeySources.exists(admin.org().id(), source)) {
            throw CredrosterException.notFound("source");
        }
        Map<String, String> values = new LinkedHashMap<>();
        if (body.settings() != null) {
            // Empty values are kept: an empty authScheme means "send the key on its own".
            body.settings().forEach((k, v) -> {
                if (k != null && !k.isBlank()) {
                    values.put(k.trim(), v == null ? "" : v.trim());
                }
            });
        }
        sourceConfig.save(admin, source, body.baseUrl(), values);
        if (named) {
            return toDto(apiKeySources.get(admin.org().id(), source));
        }
        SourceDescriptor descriptor = sources.descriptors().stream().filter(d -> d.id().equals(source))
                .findFirst().orElseThrow(() -> CredrosterException.notFound("source"));
        return toDto(admin, descriptor);
    }

    private SourceDto toDto(Principal admin, SourceDescriptor descriptor) {
        SourceSettings settings = sourceConfig.get(admin.org().id(), descriptor.id());
        return new SourceDto(descriptor.id(), descriptor.displayName(), "builtin", settings.baseUrl(),
                settings.values(), scopes(sources.get(descriptor.id())),
                sources.get(descriptor.id()).canRevoke(settings));
    }

    private SourceDto toDto(ApiKeySources.Configured c) {
        return new SourceDto(c.id(), c.name(), "apikey", null, c.settings().values(),
                scopes(sources.get(c.id())), sources.get(c.id()).canRevoke(c.settings()));
    }

    /** What a spec's scope picker offers for this source: grouped known scopes, or none when it cannot check. */
    static ScopesDto scopes(CredentialSource source) {
        if (!source.descriptor().supports(Capability.INTROSPECT_SCOPES)) {
            return new ScopesDto(false, List.of(), List.of());
        }
        Map<String, List<String>> groups = source.scopeGroups();
        java.util.Set<String> grouped = new java.util.HashSet<>(groups.keySet());
        groups.values().forEach(grouped::addAll);
        List<ScopeGroupDto> out = new java.util.ArrayList<>();
        groups.forEach((parent, children) -> out.add(new ScopeGroupDto(parent, children)));
        List<String> alone = source.descriptor().knownScopes().stream().filter(s -> !grouped.contains(s)).sorted()
                .toList();
        if (!alone.isEmpty()) {
            out.add(new ScopeGroupDto(null, alone));
        }
        List<SuggestionGroupDto> suggestions = new java.util.ArrayList<>();
        if (out.isEmpty()) {
            source.scopeSuggestions().forEach((label, names) -> suggestions.add(new SuggestionGroupDto(label, names)));
        }
        return new ScopesDto(true, out, suggestions);
    }

    // ---- users ----

    /** What would stop working without this person: their credentials and the applications reading them. */
    @Get("/users/{id}/impact")
    public PersonImpactDto impact(HttpRequest<?> request, Authentication authentication, @PathVariable UUID id) {
        DependencyService.PersonImpact impact = dependencies.impact(admin(request, authentication), id);
        return new PersonImpactDto(impact.user().id().toString(), impact.user().name(), impact.user().email(),
                impact.specs().stream().map(CredentialsApiController::toDto).toList(),
                List.copyOf(impact.applications()), List.copyOf(impact.sourceAccounts()), impact.activeTokens(),
                (int) DependencyService.RECENT.toDays());
    }

    /**
     * Offboards a person: deactivates them, revokes their exchange tokens and credentials (at the source too where
     * it can be), and returns the report. Preview what it affects with the impact call first.
     */
    /**
     * Looks up a leaked value: which credentials (in any state) or exchange token it is, whose, and who reads it. The
     * value is fingerprinted or hashed for the lookup and not kept.
     */
    @Post("/leaks")
    public LeakReportDto leak(HttpRequest<?> request, Authentication authentication, @Body LeakRequest body) {
        LeakService.Report report = leaks.lookup(admin(request, authentication),
                SecretValue.of(body.value() == null ? "" : body.value()));
        List<LeakCredentialDto> credentials = report.credentials().stream().map(m -> new LeakCredentialDto(
                m.credential().id().toString(), m.credential().state().name(), m.credential().stateReason(),
                m.spec() == null ? "(deleted spec)" : m.spec().name(), m.spec() == null ? "" : m.spec().key(),
                m.spec() == null ? "" : m.spec().source(), m.credential().sourceAccount(),
                m.owner().id().toString(), m.owner().name(), m.owner().email(), m.owner().isIdentity(),
                m.owner().isActive(),
                m.credential().state() != CredentialState.REVOKED && m.credential().state() != CredentialState.REJECTED,
                m.dependents().stream().map(d -> new DependentDto(d.id().toString(), d.kind().name(), d.application(),
                        d.status(), d.expiry(), d.lastReadAt(), d.recentReads())).toList())).toList();
        LeakService.TokenMatch t = report.token();
        return new LeakReportDto(credentials, t == null ? null : new LeakTokenDto(t.token().id().toString(),
                t.token().application(), t.status(), t.owner().id().toString(), t.owner().name()));
    }

    @Get("/settings/scim")
    public ScimDto scim(HttpRequest<?> request, Authentication authentication) {
        var token = scimTokens.current(admin(request, authentication));
        return new ScimDto(token.isPresent(), token.map(ScimToken::createdAt).orElse(null), SCIM_PATH);
    }

    /** Generates the SCIM token, replacing any earlier one; the value is returned once. */
    @Post("/settings/scim/token")
    public ScimTokenDto generateScimToken(HttpRequest<?> request, Authentication authentication) {
        return new ScimTokenDto(scimTokens.generate(admin(request, authentication)), SCIM_PATH);
    }

    @Delete("/settings/scim/token")
    public HttpResponse<?> revokeScimToken(HttpRequest<?> request, Authentication authentication) {
        scimTokens.revoke(admin(request, authentication));
        return HttpResponse.noContent();
    }

    // ---- admin API keys (for automation: Terraform, CI) ----

    /** The organization's admin API keys, newest first. Values are never returned, only each key's status. */
    @Get("/settings/api-keys")
    public List<ApiKeyDto> apiKeys(HttpRequest<?> request, Authentication authentication) {
        Principal admin = admin(request, authentication);
        Map<UUID, String> names = organizations.allUsers(admin.org().id()).stream()
                .collect(Collectors.toMap(OrganizationUser::id, OrganizationUser::name, (a, b) -> a));
        return apiKeys.list(admin).stream().map(key -> toDto(key, names)).toList();
    }

    /** Creates an admin API key; the value is returned once. */
    @Post("/settings/api-keys")
    public HttpResponse<CreatedApiKeyDto> createApiKey(HttpRequest<?> request, Authentication authentication,
                                                       @Body CreateApiKeyRequest body) {
        Principal admin = admin(request, authentication);
        Map<UUID, String> names = organizations.allUsers(admin.org().id()).stream()
                .collect(Collectors.toMap(OrganizationUser::id, OrganizationUser::name, (a, b) -> a));
        AdminApiKeyService.Created created = apiKeys.create(admin, body.name(), body.expiresAt(), body.scope());
        return HttpResponse.created(new CreatedApiKeyDto(toDto(created.key(), names), created.value()));
    }

    @Delete("/settings/api-keys/{id}")
    public HttpResponse<?> revokeApiKey(HttpRequest<?> request, Authentication authentication, @PathVariable UUID id) {
        apiKeys.revoke(admin(request, authentication), id);
        return HttpResponse.noContent();
    }

    private ApiKeyDto toDto(AdminApiKey key, Map<UUID, String> names) {
        String status = key.revoked() ? "REVOKED" : key.isExpired(Instant.now()) ? "EXPIRED" : "ACTIVE";
        String createdBy = key.createdBy() == null ? null : names.get(key.createdBy());
        return new ApiKeyDto(key.id().toString(), key.name(), createdBy, key.createdAt(), key.expiresAt(),
                key.lastUsedAt(), status, key.scope());
    }

    @Post("/users/{id}/offboard")
    public OffboardingDto offboard(HttpRequest<?> request, Authentication authentication, @PathVariable UUID id) {
        return toDto(offboardings.offboard(admin(request, authentication), id));
    }

    @Get("/offboardings")
    public List<OffboardingDto> offboardings(HttpRequest<?> request, Authentication authentication,
                                             @QueryValue @Nullable String user) {
        return offboardings.list(admin(request, authentication), ApiSupport.parse(user)).stream()
                .map(AdminApiController::toDto).toList();
    }

    @Get("/offboardings/{id}")
    public OffboardingDto offboarding(HttpRequest<?> request, Authentication authentication, @PathVariable UUID id) {
        return toDto(offboardings.get(admin(request, authentication), id));
    }

    private static OffboardingDto toDto(OffboardingService.Result r) {
        return new OffboardingDto(r.offboarding().id().toString(), r.offboarding().userId().toString(),
                r.offboarding().startedAt(), r.report(), r.report().needsManualRevocation().size());
    }

    @Get("/users")
    public List<UserDto> users(HttpRequest<?> request, Authentication authentication) {
        Principal admin = admin(request, authentication);
        // People and identities. Teams have their own page, and system actors are never shown.
        return organizations.allUsers(admin.org().id()).stream()
                .filter(u -> u.type() == UserType.PERSON || u.type() == UserType.IDENTITY)
                .map(u -> toDto(u, admin)).toList();
    }

    @Post("/users/person")
    public HttpResponse<UserDto> addPerson(HttpRequest<?> request, Authentication authentication,
                                           @Body AddPersonRequest body) {
        Principal admin = admin(request, authentication);
        return HttpResponse.created(toDto(organizations.addPerson(admin, body.email(), body.name(), body.admin()),
                admin));
    }

    @Post("/users/{id}/status")
    public UserDto setStatus(HttpRequest<?> request, Authentication authentication, @PathVariable UUID id,
                             @Body StatusRequest body) {
        Principal admin = admin(request, authentication);
        UserStatus status = "ACTIVE".equals(body.status()) ? UserStatus.ACTIVE : UserStatus.DEACTIVATED;
        if (id.equals(admin.user().id()) && status == UserStatus.DEACTIVATED) {
            throw CredrosterException.invalid("you cannot deactivate yourself");
        }
        return toDto(organizations.setStatus(admin, id, status), admin);
    }

    @Post("/users/{id}/admin")
    public UserDto setAdmin(HttpRequest<?> request, Authentication authentication, @PathVariable UUID id,
                            @Body AdminRequest body) {
        Principal admin = admin(request, authentication);
        if (id.equals(admin.user().id()) && !body.admin()) {
            throw CredrosterException.invalid("you cannot remove your own admin access");
        }
        return toDto(organizations.setAdmin(admin, id, body.admin()), admin);
    }

    /** {@code you} marks the signed-in admin's own row, where the page leaves out actions on yourself. */
    private static UserDto toDto(OrganizationUser u, Principal admin) {
        return new UserDto(u.id().toString(), u.name(), u.email(), u.type().name(), u.status().name(), u.isActive(),
                u.isIdentity(), u.admin(), u.id().equals(admin.user().id()));
    }

    // ---- settings ----

    @Get("/settings")
    public SettingsDto settings(HttpRequest<?> request, Authentication authentication) {
        return toDto(settings.load(api.principal(request, authentication)));
    }

    @Put("/settings/profile")
    public SettingsDto saveProfile(HttpRequest<?> request, Authentication authentication,
                                   @Body SaveProfileRequest body) {
        return toDto(settings.saveProfile(api.principal(request, authentication),
                new OrganizationSettingsService.ProfileInput(body.name(), body.domain(), body.contactName(),
                        body.contactEmail())));
    }

    @Put("/settings/admin-groups")
    public SettingsDto saveAdminGroups(HttpRequest<?> request, Authentication authentication,
                                       @Body SaveAdminGroupsRequest body) {
        return toDto(settings.saveAdminGroups(api.principal(request, authentication), body.groups()));
    }

    @Post("/settings/admins")
    public SettingsDto addAdmin(HttpRequest<?> request, Authentication authentication, @Body AddAdminRequest body) {
        Principal admin = admin(request, authentication);
        organizations.grantAdmin(admin, body.email() == null ? "" : body.email().trim());
        return toDto(settings.load(admin));
    }

    @Post("/settings/admins/{id}/remove")
    public SettingsDto removeAdmin(HttpRequest<?> request, Authentication authentication, @PathVariable UUID id) {
        Principal admin = admin(request, authentication);
        organizations.revokeAdmin(admin, id);
        return toDto(settings.load(admin));
    }

    @Put("/settings/secret-store")
    public SettingsDto saveSecretStore(HttpRequest<?> request, Authentication authentication,
                                       @Body SaveSecretStoreRequest body) {
        String requested = body.mode() == null ? "" : body.mode();
        OrganizationSettingsService.StoreMode mode;
        String backend = null;
        if (stores.backend(requested).isPresent()) {
            mode = OrganizationSettingsService.StoreMode.BACKEND;
            backend = requested;
        } else {
            try {
                mode = OrganizationSettingsService.StoreMode.valueOf(requested);
            } catch (IllegalArgumentException e) {
                throw CredrosterException.invalid("Choose how values are stored.");
            }
            if (mode == OrganizationSettingsService.StoreMode.BACKEND) {
                throw CredrosterException.invalid("Choose how values are stored.");
            }
        }
        return toDto(settings.saveSecretStore(api.principal(request, authentication),
                new OrganizationSettingsService.SecretStoreInput(mode, backend, body.settings(), body.secrets())));
    }

    /** Tests connectivity to the organization's configured secret store without changing anything. */
    @Post("/settings/secret-store/test")
    public SecretStoreTestDto testSecretStore(HttpRequest<?> request, Authentication authentication) {
        var result = settings.testSecretStore(api.principal(request, authentication));
        return new SecretStoreTestDto(result.ok(), result.message());
    }

    @Put("/settings/tokens")
    public SettingsDto saveTokenSettings(HttpRequest<?> request, Authentication authentication,
                                         @Body SaveTokenSettingsRequest body) {
        return toDto(settings.saveTokens(api.principal(request, authentication), body.maxHours(),
                body.defaultHours()));
    }

    private SettingsDto toDto(Organization org) {
        var reason = settings.lockedReason(org);
        boolean onBackend = settings.mode(org) == OrganizationSettingsService.StoreMode.BACKEND;
        List<String> modes = new java.util.ArrayList<>(settings.availableModes().stream()
                .map(Enum::name).sorted().toList());
        stores.backends().forEach(b -> modes.add(b.type()));
        var store = new SecretStoreDto(onBackend ? org.secretStoreType() : settings.mode(org).name(),
                modes,
                reason.isPresent(), reason.orElse(null),
                stores.backends().stream().map(b -> new StoreBackendDto(b.type(), b.displayName(), b.fields().stream()
                        .map(f -> new StoreFieldDto(f.name(), f.label(), f.required(), f.secret(), f.description(),
                                f.placeholder(), f.options(), f.defaultValue(), f.onlyWhen())).toList())).toList(),
                onBackend ? stores.settingsOf(org.id()) : Map.of(),
                onBackend ? List.copyOf(stores.secretsOf(org).keySet()) : List.of());
        var tokens = new TokenSettingsDto(org.exchangeTokenMaxExpiry().toHours(),
                org.exchangeTokenDefaultExpiry().toHours());
        var profile = new ProfileDto(org.name(), org.domain(), org.contactName(), org.contactEmail());
        return new SettingsDto(org.name(), org.code(), profile, admins(org), store, tokens);
    }

    /** People flagged admin, plus the bootstrap admins from configuration (for the default organization). */
    private AdminsDto admins(Organization org) {
        List<AdminPersonDto> people = new java.util.ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (OrganizationUser u : organizations.allUsers(org.id())) {
            if (u.admin() && u.isActive() && !u.isIdentity()) {
                boolean bootstrap = defaultOrganization.isConfiguredAdmin(org, u.email());
                people.add(new AdminPersonDto(u.id().toString(), u.name(), u.email(), bootstrap));
                seen.add(u.email());
            }
        }
        if (defaultOrganization.isDefault(org)) {
            for (String email : defaultOrganization.bootstrapAdmins()) {
                if (!seen.contains(email)) {
                    people.add(new AdminPersonDto(null, email, email, true));
                }
            }
        }
        people.sort(java.util.Comparator.comparing(AdminPersonDto::email));
        return new AdminsDto(List.copyOf(org.adminGroups()), List.copyOf(defaultOrganization.configuredAdminGroups(org)),
                people);
    }
}
