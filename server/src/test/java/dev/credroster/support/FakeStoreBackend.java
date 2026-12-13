package dev.credroster.support;

import dev.credroster.secretstore.SecretStore;
import dev.credroster.secretstore.SecretStoreBackend;
import dev.credroster.secretstore.SecretStoreException;
import dev.credroster.secretstore.SecretValue;
import jakarta.inject.Singleton;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A secret store backend for tests: a region setting, an auth choice, and an API key that must be "good". Values live
 * in memory, per region, so tests can check where they went.
 */
@Singleton
public class FakeStoreBackend implements SecretStoreBackend {

    public static final Map<String, Map<String, String>> STORES = new ConcurrentHashMap<>();

    /** When set, {@link #open} fails as if the store were unreachable, to exercise the connectivity check. */
    public static volatile boolean unreachable = false;

    @Override
    public String type() {
        return "fake";
    }

    @Override
    public String displayName() {
        return "Fake cloud store";
    }

    @Override
    public List<Field> fields() {
        return List.of(
                Field.text("region", "Region", true, "Where values are kept", "eu-1"),
                Field.choice("auth", "Authentication", List.of("key", "ambient"), "key", null),
                Field.secret("apiKey", "API key", true, "Needs write access").when("auth", "key"));
    }

    @Override
    public SecretStore open(Config config) {
        if (unreachable) {
            throw new SecretStoreException("the fake store could not be reached");
        }
        if (config.setting("auth", "key").equals("key") && !"good".equals(config.secret("apiKey"))) {
            throw new SecretStoreException("the fake store refused the API key");
        }
        Map<String, String> values = STORES.computeIfAbsent(config.setting("region", ""), r -> new ConcurrentHashMap<>());
        return new SecretStore() {
            @Override
            public String type() {
                return "fake";
            }

            @Override
            public void put(String path, SecretValue value) {
                values.put(config.organizationId() + "/" + path, value.reveal());
            }

            @Override
            public Optional<SecretValue> get(String path) {
                return Optional.ofNullable(values.get(config.organizationId() + "/" + path)).map(SecretValue::of);
            }

            @Override
            public void delete(String path) {
                values.remove(config.organizationId() + "/" + path);
            }
        };
    }
}
