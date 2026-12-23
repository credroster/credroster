package dev.credroster.spec;

import dev.credroster.audit.AuditAction;
import dev.credroster.audit.AuditEvent;
import dev.credroster.audit.AuditService;
import dev.credroster.common.CredrosterException;
import dev.credroster.credential.Credential;
import dev.credroster.credential.CredentialChecks;
import dev.credroster.credential.CredentialRepository;
import dev.credroster.exchange.ExchangeTokenSpecRepository;
import dev.credroster.org.Principal;
import dev.credroster.source.ApiKeySources;
import dev.credroster.source.CredentialSource;
import dev.credroster.source.SourceConfigService;
import dev.credroster.source.SourceRegistry;
import dev.credroster.source.SpecCheck;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.transaction.annotation.Transactional;
import jakarta.inject.Singleton;

import java.time.Clock;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@Singleton
public class CredentialSpecService {

    private final CredentialSpecRepository repository;
    private final SourceRegistry sources;
    private final SourceConfigService sourceConfig;
    private final AuditService audit;
    private final Clock clock;
    private final CredentialRepository credentials;
    private final ExchangeTokenSpecRepository tokenSpecs;
    private final ApiKeySources apiKeySources;
    private final CredentialChecks checks;

    public CredentialSpecService(CredentialSpecRepository repository, SourceRegistry sources,
                                 SourceConfigService sourceConfig, AuditService audit, Clock clock,
                                 CredentialRepository credentials, ExchangeTokenSpecRepository tokenSpecs,
                                 ApiKeySources apiKeySources, CredentialChecks checks) {
        this.checks = checks;
        this.apiKeySources = apiKeySources;
        this.credentials = credentials;
        this.tokenSpecs = tokenSpecs;
        this.repository = repository;
        this.sources = sources;
        this.sourceConfig = sourceConfig;
        this.audit = audit;
        this.clock = clock;
    }

    /** Creates a spec whose key is suggested from its name. */
    @Transactional
    public CredentialSpec create(Principal admin, String name, String source, @Nullable String description,
                                 @Nullable String instructions, Set<String> scopes, boolean allowUnverified,
                                 @Nullable String rotationPolicy) {
        return create(admin, name, null, source, description, instructions, scopes, allowUnverified,
                rotationPolicy);
    }

    /**
     * Creates a spec. The key is what applications use in {@code /api/v1/credentials/{key}}; it is fixed once the spec
     * exists, so applications never break. Without a key, one is suggested from the name.
     */
    @Transactional
    public CredentialSpec create(Principal admin, String name, @Nullable String key, String source,
                                 @Nullable String description, @Nullable String instructions, Set<String> scopes,
                                 boolean allowUnverified, @Nullable String rotationPolicy) {
        return create(admin, name, key, source, description, instructions, scopes, allowUnverified, rotationPolicy,
                true);
    }

    /** As above, choosing whether replaced values are revoked at the source (default: yes). */
    @Transactional
    public CredentialSpec create(Principal admin, String name, @Nullable String key, String source,
                                 @Nullable String description, @Nullable String instructions, Set<String> scopes,
                                 boolean allowUnverified, @Nullable String rotationPolicy, boolean revokeReplaced) {
        admin.requireAdmin();
        if (name == null || name.isBlank()) {
            throw CredrosterException.invalid("name is required");
        }
        UUID orgId = admin.org().id();
        if (repository.findByOrganizationIdAndName(orgId, name.trim()).isPresent()) {
            throw CredrosterException.conflict("a spec with this name already exists");
        }
        String k = key == null || key.isBlank() ? CredentialSpec.suggestKey(name) : key.trim();
        if (!CredentialSpec.KEY.matcher(k).matches()) {
            throw CredrosterException.invalid("The key may use lowercase letters, digits, dashes and underscores "
                    + "(1-64 characters, starting and ending with a letter or digit), for example github-packages.");
        }
        if (repository.findByOrganizationIdAndKey(orgId, k).isPresent()) {
            throw CredrosterException.conflict("a spec with the key " + k + " already exists");
        }
        if (ApiKeySources.isInstance(source) && !apiKeySources.exists(orgId, source)) {
            throw CredrosterException.invalid("unknown source: " + source);
        }
        CredentialSource adapter = sources.get(source);
        boolean checksScopes = checksScopes(adapter);
        CredentialSpec spec = new CredentialSpec(UUID.randomUUID(), orgId, name.trim(), k, source, description,
                instructions, CredentialSpec.joinScopes(checksScopes ? scopes : Set.of()),
                allowUnverified || !checksScopes, rotationPolicy, clock.instant(), revokeReplaced, null);
        SpecCheck check = adapter.checkSpec(spec, sourceConfig.get(orgId, source));
        if (!check.valid()) {
            throw CredrosterException.invalid(String.join("; ", check.problems()));
        }
        repository.save(spec);
        audit.record(AuditEvent.of(orgId, AuditAction.SPEC_CREATED).actor(admin.user().id())
                .target("spec", spec.id()).with("spec", spec.key()).with("name", spec.name()).detail(spec.name()));
        return spec;
    }

    /**
     * Changes a spec. The source stays fixed, since existing credentials were checked by it. When the scopes or whether
     * unverified credentials are accepted change, every credential of the spec still in use is checked again at once
     * (in the background): one that no longer matches is degraded, and stops being served, within seconds.
     */
    @Transactional
    public CredentialSpec update(Principal admin, UUID id, String name, @Nullable String description,
                                 @Nullable String instructions, Set<String> scopes, boolean allowUnverified) {
        return update(admin, id, name, description, instructions, scopes, allowUnverified, null);
    }

    /** As above; {@code revokeReplaced} null keeps the current setting. */
    @Transactional
    public CredentialSpec update(Principal admin, UUID id, String name, @Nullable String description,
                                 @Nullable String instructions, Set<String> scopes, boolean allowUnverified,
                                 @Nullable Boolean revokeReplaced) {
        admin.requireAdmin();
        UUID orgId = admin.org().id();
        CredentialSpec current = get(orgId, id);
        if (name == null || name.isBlank()) {
            throw CredrosterException.invalid("name is required");
        }
        String trimmed = name.trim();
        repository.findByOrganizationIdAndName(orgId, trimmed).filter(other -> !other.id().equals(id))
                .ifPresent(other -> {
                    throw CredrosterException.conflict("a spec with this name already exists");
                });
        boolean checksScopes = checksScopes(sources.get(current.source()));
        CredentialSpec updated = new CredentialSpec(current.id(), orgId, trimmed, current.key(), current.source(),
                description,
                instructions, CredentialSpec.joinScopes(checksScopes ? scopes : Set.of()),
                allowUnverified || !checksScopes, current.rotationPolicy(),
                current.createdAt(), revokeReplaced == null ? current.revokeReplaced() : revokeReplaced,
                current.archivedAt());
        SpecCheck check = sources.get(current.source()).checkSpec(updated, sourceConfig.get(orgId,
                current.source()));
        if (!check.valid()) {
            throw CredrosterException.invalid(String.join("; ", check.problems()));
        }
        repository.update(updated);
        audit.record(AuditEvent.of(orgId, AuditAction.SPEC_UPDATED).actor(admin.user().id()).target("spec", id)
                .with("name", trimmed).with("scopes", List.copyOf(updated.scopeSet()))
                .with("allowUnverified", allowUnverified).with("revokeReplaced", updated.revokeReplaced())
                .detail(trimmed + " scopes=" + updated.scopes() + " allowUnverified=" + allowUnverified
                        + " revokeReplaced=" + updated.revokeReplaced()));
        if (!current.scopeSet().equals(updated.scopeSet()) || current.allowUnverified() != updated.allowUnverified()) {
            recheckCredentials(admin, updated);
        }
        return updated;
    }

    /**
     * Brings forward the next check of each of the spec's credentials that still holds a value. Only job rows are
     * written here, in the caller's transaction; the job runners do the checks and audit each one.
     */
    private void recheckCredentials(Principal admin, CredentialSpec spec) {
        List<Credential> live = credentials.findBySpecIdInAndStateIn(List.of(spec.id()), LIVE).stream()
                .filter(c -> c.valueReference() != null).toList();
        if (live.isEmpty()) {
            return;
        }
        live.forEach(c -> checks.checkNow(c.id()));
        audit.record(AuditEvent.of(spec.organizationId(), AuditAction.SPEC_RECHECK_STARTED).actor(admin.user().id())
                .target("spec", spec.id()).with("name", spec.name()).with("credentials", live.size())
                .detail(spec.name() + ": " + live.size() + (live.size() == 1 ? " credential" : " credentials")));
    }

    /** Deletes a spec nothing uses yet. Once credentials or exchange tokens refer to it, archive it instead. */
    @Transactional
    public void delete(Principal admin, UUID id) {
        admin.requireAdmin();
        UUID orgId = admin.org().id();
        CredentialSpec spec = get(orgId, id);
        long credentialCount = credentials.countBySpecId(id);
        long tokenCount = tokenSpecs.countBySpecId(id);
        if (credentialCount > 0 || tokenCount > 0) {
            throw CredrosterException.conflict("This spec is in use (" + credentialCount
                    + (credentialCount == 1 ? " credential, " : " credentials, ") + tokenCount
                    + (tokenCount == 1 ? " exchange token" : " exchange tokens")
                    + "), so it cannot be deleted. Archive it instead.");
        }
        repository.delete(spec);
        audit.record(AuditEvent.of(orgId, AuditAction.SPEC_DELETED).actor(admin.user().id()).target("spec", id)
                .with("name", spec.name()).detail(spec.name()));
    }

    /** Credentials that still count: submitted, valid, or valid once and since degraded. */
    private static final java.util.List<dev.credroster.credential.CredentialState> LIVE = java.util.Arrays.stream(
            dev.credroster.credential.CredentialState.values()).filter(state -> !state.isTerminal()).toList();

    /**
     * Archives a spec nobody uses any more: its credentials are all revoked, rejected or expired. It disappears from the
     * lists people choose from and takes no new credentials, tokens or trust policies; its key, its history and the audit
     * trail stay. Unlike deleting, this works however many credentials refer to it.
     */
    @Transactional
    public CredentialSpec archive(Principal admin, UUID id) {
        admin.requireAdmin();
        UUID orgId = admin.org().id();
        CredentialSpec spec = get(orgId, id);
        if (spec.isArchived()) {
            return spec;
        }
        long live = credentials.countBySpecIdAndStateIn(id, LIVE);
        if (live > 0) {
            throw CredrosterException.conflict("This spec still has " + live
                    + (live == 1 ? " credential" : " credentials") + " that " + (live == 1 ? "is" : "are")
                    + " pending, active or degraded. Revoke " + (live == 1 ? "it" : "them") + " first.");
        }
        CredentialSpec archived = withArchivedAt(spec, clock.instant());
        repository.update(archived);
        audit.record(AuditEvent.of(orgId, AuditAction.SPEC_ARCHIVED).actor(admin.user().id()).target("spec", id)
                .with("name", spec.name()).detail(spec.name()));
        return archived;
    }

    /** Brings an archived spec back, with its key and settings as they were. */
    @Transactional
    public CredentialSpec unarchive(Principal admin, UUID id) {
        admin.requireAdmin();
        UUID orgId = admin.org().id();
        CredentialSpec spec = get(orgId, id);
        if (!spec.isArchived()) {
            return spec;
        }
        CredentialSpec restored = withArchivedAt(spec, null);
        repository.update(restored);
        audit.record(AuditEvent.of(orgId, AuditAction.SPEC_UNARCHIVED).actor(admin.user().id()).target("spec", id)
                .with("name", spec.name()).detail(spec.name()));
        return restored;
    }

    private static CredentialSpec withArchivedAt(CredentialSpec s, @Nullable java.time.Instant archivedAt) {
        return new CredentialSpec(s.id(), s.organizationId(), s.name(), s.key(), s.source(), s.description(),
                s.instructions(), s.scopes(), s.allowUnverified(), s.rotationPolicy(), s.createdAt(),
                s.revokeReplaced(), archivedAt);
    }

    /** A spec that may take new credentials, tokens and trust policies: not archived. */
    public CredentialSpec getActive(UUID organizationId, UUID id) {
        CredentialSpec spec = get(organizationId, id);
        if (spec.isArchived()) {
            throw CredrosterException.conflict("The spec " + spec.name() + " is archived. Unarchive it to use it.");
        }
        return spec;
    }

    /**
     * Whether a source reports what a credential may do. When it cannot (API keys), scopes on a spec would never be
     * checked, so none are stored; and its credentials can only ever be attested, so the spec always accepts that.
     */
    static boolean checksScopes(CredentialSource source) {
        return source.descriptor().supports(dev.credroster.source.Capability.INTROSPECT_SCOPES);
    }

    /** A spec by its key, for the machine API. */
    public java.util.Optional<CredentialSpec> findByKey(UUID organizationId, String key) {
        return repository.findByOrganizationIdAndKey(organizationId, key);
    }

    public CredentialSpec get(UUID organizationId, UUID id) {
        return repository.findByIdAndOrganizationId(id, organizationId)
                .orElseThrow(() -> CredrosterException.notFound("credential spec"));
    }

    public List<CredentialSpec> list(UUID organizationId) {
        return repository.findByOrganizationIdOrderByName(organizationId);
    }
}
