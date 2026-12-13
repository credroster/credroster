package dev.credroster.secretstore;

import java.util.Map;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Comparator;
import java.io.IOException;
import io.micronaut.serde.ObjectMapper;
import dev.credroster.org.Organization;
import io.micronaut.context.annotation.Value;
import jakarta.inject.Singleton;

import java.util.Optional;
import java.util.UUID;

/**
 * Resolves the secret store for an organization. Value references have the form {@code <type>:<path>} so a value can
 * always be read back from the store that wrote it.
 *
 * <p>An organization uses one of: Credroster's own (platform) store, type {@code platform}, with its values under
 * {@code orgs/<id>/}; a {@link SecretStoreBackend} of its own (OpenBao, Vault, AWS, Azure, Google), its settings in
 * {@code secret_store_settings} and its secrets in the platform store at {@code secretStoreConfigRef}; or the in-memory
 * store when that is switched on for development.
 */
@Singleton
public class SecretStoreRegistry {

    /** The type of Credroster's own (platform) store, in organization settings and value references. */
    public static final String PLATFORM_TYPE = "platform";

    private final InMemorySecretStore memory;
    private final PlatformSecrets platform;
    private final boolean memoryEnabled;
    private final Map<String, SecretStoreBackend> backends;
    private final StoreSettingsRepository storeSettings;
    private final ObjectMapper json;

    public SecretStoreRegistry(InMemorySecretStore memory, PlatformSecrets platform,
                               @Value("${credroster.secret-store.memory.enabled:false}") boolean memoryEnabled,
                               List<SecretStoreBackend> backends, StoreSettingsRepository storeSettings,
                               ObjectMapper json) {
        this.backends = new LinkedHashMap<>();
        backends.stream().sorted(Comparator.comparing(SecretStoreBackend::displayName))
                .forEach(b -> this.backends.put(b.type(), b));
        this.storeSettings = storeSettings;
        this.json = json;
        this.memory = memory;
        this.platform = platform;
        this.memoryEnabled = memoryEnabled;
    }

    /**
     * An organization that keeps its values in "Credroster's own store" writes them under its own {@code orgs/<id>/}
     * prefix in the one platform store, whatever backend the operator configured.
     */
    private SecretStore managedStore(UUID organizationId) {
        return new PrefixedStore(platform.store(), PLATFORM_TYPE, "orgs/" + organizationId + "/");
    }

    public boolean memoryAvailable() {
        return memoryEnabled;
    }

    // ---- backends (AWS, Azure, Google, Vault...) ----

    /** The secret store backends an organization can choose, by display name. */
    public List<SecretStoreBackend> backends() {
        return List.copyOf(backends.values());
    }

    public Optional<SecretStoreBackend> backend(String type) {
        return Optional.ofNullable(type == null ? null : backends.get(type));
    }

    /** Whether the organization keeps its values in one of the backends (rather than the platform store or memory). */
    public boolean usesBackend(Organization org) {
        return backends.containsKey(org.secretStoreType());
    }

    /** The organization's saved backend settings (non-secret). */
    public Map<String, String> settingsOf(UUID organizationId) {
        return storeSettings.findById(organizationId).map(s -> readMap(s.settings())).orElse(Map.of());
    }

    public void saveSettings(UUID organizationId, Map<String, String> settings) {
        StoreSettings row = new StoreSettings(organizationId, writeMap(settings));
        if (storeSettings.existsById(organizationId)) {
            storeSettings.update(row);
        } else {
            storeSettings.save(row);
        }
    }

    /** The organization's saved backend secrets, from Credroster's own secret store. */
    public Map<String, String> secretsOf(Organization org) {
        if (org.secretStoreConfigRef() == null) {
            return Map.of();
        }
        return platform.get(org.secretStoreConfigRef()).map(v -> readMap(v.reveal())).orElse(Map.of());
    }

    public String writeSecrets(Map<String, String> secrets) {
        return writeMap(secrets);
    }

    /** Checks that a backend configuration can hold values: write, read back, delete. */
    public void verifyBackend(SecretStoreBackend backend, SecretStoreBackend.Config config) {
        probe(backend.open(config));
    }

    private Map<String, String> readMap(String text) {
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> raw = json.readValue(text, Map.class);
            Map<String, String> out = new LinkedHashMap<>();
            raw.forEach((k, v) -> out.put(k, v == null ? null : String.valueOf(v)));
            return out;
        } catch (IOException e) {
            throw new SecretStoreException("the secret store settings could not be read");
        }
    }

    private String writeMap(Map<String, String> map) {
        try {
            return json.writeValueAsString(map);
        } catch (IOException e) {
            throw new SecretStoreException("the secret store settings could not be written");
        }
    }

    /** Stores a value and returns the reference to persist. */
    public String put(Organization org, String path, SecretValue value) {
        SecretStore store = storeForType(org, org.secretStoreType());
        store.put(path, value);
        return store.type() + ":" + path;
    }

    public Optional<SecretValue> get(Organization org, String reference) {
        Ref ref = Ref.parse(reference);
        return storeForType(org, ref.type()).get(ref.path());
    }

    public void delete(Organization org, String reference) {
        Ref ref = Ref.parse(reference);
        storeForType(org, ref.type()).delete(ref.path());
    }

    /** Checks that the platform store can hold this organization's values: write, read back, delete. */
    public void verifyManaged(UUID organizationId) {
        probe(managedStore(organizationId));
    }

    private static void probe(SecretStore store) {
        String path = "probe/" + UUID.randomUUID();
        store.put(path, SecretValue.of("probe"));
        try {
            Optional<SecretValue> read = store.get(path);
            if (read.isEmpty() || !"probe".equals(read.get().reveal())) {
                throw new SecretStoreException("the secret store accepted a value but did not return it");
            }
        } finally {
            store.delete(path);
        }
    }

    private SecretStore storeForType(Organization org, String type) {
        return switch (type) {
            case InMemorySecretStore.TYPE -> {
                if (!memoryEnabled) {
                    throw new SecretStoreException("the in-memory secret store is disabled");
                }
                yield memory;
            }
            case PLATFORM_TYPE -> managedStore(org.id());
            default -> {
                SecretStoreBackend backend = backends.get(type);
                if (backend == null) {
                    throw new SecretStoreException("unsupported secret store type: " + type);
                }
                if (!type.equals(org.secretStoreType())) {
                    // A value kept in a backend the organization no longer uses: its settings are gone.
                    throw new SecretStoreException("the organization no longer uses the " + backend.displayName()
                            + " secret store");
                }
                yield backend.open(new SecretStoreBackend.Config(org.id(), settingsOf(org.id()), secretsOf(org)));
            }
        };
    }

    private record Ref(String type, String path) {
        static Ref parse(String reference) {
            int idx = reference == null ? -1 : reference.indexOf(':');
            if (idx <= 0) {
                throw new SecretStoreException("malformed value reference");
            }
            return new Ref(reference.substring(0, idx), reference.substring(idx + 1));
        }
    }

    /**
     * Keeps an organization's values under its own prefix in the delegate store, reporting a fixed {@code type} (so a
     * value reference stays stable even though the underlying platform backend may be anything).
     */
    private record PrefixedStore(SecretStore delegate, String type, String prefix) implements SecretStore {
        @Override
        public void put(String path, SecretValue value) {
            delegate.put(prefix + path, value);
        }

        @Override
        public Optional<SecretValue> get(String path) {
            return delegate.get(prefix + path);
        }

        @Override
        public void delete(String path) {
            delegate.delete(prefix + path);
        }
    }
}
