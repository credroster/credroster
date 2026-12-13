package dev.credroster.secretstore;

import jakarta.inject.Singleton;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/** Development and test store only. Values are lost on restart. */
@Singleton
public class InMemorySecretStore implements SecretStore {

    public static final String TYPE = "memory";

    private final Map<String, SecretValue> values = new ConcurrentHashMap<>();

    @Override
    public String type() {
        return TYPE;
    }

    @Override
    public void put(String path, SecretValue value) {
        values.put(path, value);
    }

    @Override
    public Optional<SecretValue> get(String path) {
        return Optional.ofNullable(values.get(path));
    }

    @Override
    public void delete(String path) {
        values.remove(path);
    }
}
