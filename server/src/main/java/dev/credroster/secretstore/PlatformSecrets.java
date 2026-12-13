package dev.credroster.secretstore;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;

import java.util.Optional;
import java.util.UUID;

/**
 * Credroster's own secret store: where it keeps its own secrets (the value-fingerprint key, the secrets in each
 * organization's settings) and the values of organizations that use it. The database holds only the path to each
 * secret. The backend is chosen once from {@code CREDROSTER_SECRET_STORE_PLATFORM_TYPE} by {@link PlatformStoreFactory},
 * which puts every path under {@code <prefix>/credroster/}.
 */
@Singleton
public class PlatformSecrets {

    private final SecretStore store;

    @Inject
    public PlatformSecrets(PlatformStoreFactory factory) {
        this.store = factory.resolve();
    }

    /** Over a store already resolved: for tests that wrap the store. */
    public PlatformSecrets(SecretStore store) {
        this.store = store;
    }

    /**
     * The resolved platform store itself. An organization that keeps its credential values in "Credroster's own store"
     * rides on this one, under its own {@code orgs/<id>/} prefix (see {@link SecretStoreRegistry}).
     */
    public SecretStore store() {
        return store;
    }

    public void put(String path, SecretValue value) {
        store.put(path, value);
    }

    public Optional<SecretValue> get(String path) {
        return store.get(path);
    }

    public void delete(String path) {
        store.delete(path);
    }

    /**
     * Writes, reads back and deletes a probe value, to confirm the store is usable. Throws {@link SecretStoreException}
     * when it cannot be used.
     */
    public void probe() {
        String path = "probe/" + UUID.randomUUID();
        store.put(path, SecretValue.of("probe"));
        try {
            Optional<SecretValue> read = store.get(path);
            if (read.isEmpty() || !"probe".equals(read.get().reveal())) {
                throw new SecretStoreException("the platform secret store accepted a value but did not return it");
            }
        } finally {
            store.delete(path);
        }
    }
}
