package dev.credroster.secretstore;

import java.util.Optional;

/** A backend that holds secret values. Paths are chosen by the caller; values are opaque. */
public interface SecretStore {

    /** Stable type name used in organization settings, e.g. {@code platform} or {@code aws}. */
    String type();

    void put(String path, SecretValue value);

    Optional<SecretValue> get(String path);

    void delete(String path);
}
