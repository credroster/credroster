package dev.credroster.secretstore;

import io.micronaut.core.annotation.Nullable;
import jakarta.inject.Singleton;

/**
 * Reads an environment variable by its exact name. A seam so {@link PlatformStoreFactory} can map a backend's schema to
 * {@code CREDROSTER_SECRET_STORE_*} variables without going through Micronaut's env-to-property normalisation (which does
 * not preserve the camelCase field names), and so tests can supply values without setting real environment variables.
 */
public interface EnvSource {

    @Nullable
    String get(String name);

    /** The real process environment. */
    @Singleton
    class SystemEnvSource implements EnvSource {
        @Override
        public String get(String name) {
            return System.getenv(name);
        }
    }
}
