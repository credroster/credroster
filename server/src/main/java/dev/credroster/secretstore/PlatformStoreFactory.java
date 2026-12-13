package dev.credroster.secretstore;

import io.micronaut.context.annotation.Value;
import io.micronaut.core.annotation.Nullable;
import jakarta.inject.Singleton;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Chooses the backend for Credroster's own secret store ({@link PlatformSecrets}) once, from configuration. The store is
 * org-independent: one backend for the whole deployment, not one per organization.
 *
 * <p>{@code CREDROSTER_SECRET_STORE_PLATFORM_TYPE} selects it:
 * <ul>
 *   <li>{@code bao}, {@code vault}, {@code aws}, {@code azure}, {@code gcp} — that {@link SecretStoreBackend}, configured
 *       from {@code CREDROSTER_SECRET_STORE_*} environment variables derived from the backend's own {@code fields()};
 *   <li>{@code memory} — the in-memory store (only when {@code credroster.secret-store.memory.enabled} is on, for
 *       development and tests);
 *   <li>unset — the in-memory store when it is switched on (development and tests), else an error. There is no
 *       hard-coded default: a deployment must choose its platform store from the environment.
 * </ul>
 */
@Singleton
public class PlatformStoreFactory {

    /** Environment variable prefix for the chosen backend's fields, e.g. {@code CREDROSTER_SECRET_STORE_ADDRESS}. */
    static final String ENV_PREFIX = "CREDROSTER_SECRET_STORE_";

    /** Selects the platform backend (memory, bao, vault, aws, azure, gcp). */
    static final String ENV_TYPE = ENV_PREFIX + "PLATFORM_TYPE";

    /** Set to {@code false} to skip the startup probe. */
    public static final String ENV_VERIFY_ON_START = ENV_PREFIX + "PLATFORM_VERIFY_ON_START";

    /**
     * Everything Credroster writes to its platform store is under this name, inside the operator's own prefix
     * ({@code CREDROSTER_SECRET_STORE_PREFIX}, empty by default, normally the company's name), so it cannot clash with
     * other secrets kept next to it.
     */
    static final String NAMESPACE = "credroster";

    /** The platform store has no organization; backends must not read {@code Config.organizationId()}. */
    static final UUID NO_ORG = new UUID(0L, 0L);

    private final Map<String, SecretStoreBackend> backends;
    private final InMemorySecretStore memory;
    private final EnvSource env;
    private final String type;
    private final boolean memoryEnabled;

    public PlatformStoreFactory(List<SecretStoreBackend> backends, InMemorySecretStore memory, EnvSource env,
                                @Value("${credroster.secret-store.memory.enabled:false}") boolean memoryEnabled) {
        this.backends = new LinkedHashMap<>();
        backends.forEach(b -> this.backends.put(b.type(), b));
        this.memory = memory;
        this.env = env;
        String t = env.get(ENV_TYPE);
        this.type = t == null ? "" : t.trim().toLowerCase(Locale.ROOT);
        this.memoryEnabled = memoryEnabled;
    }

    /** The resolved platform store. Throws {@link SecretStoreException} when the configuration is missing or invalid. */
    public SecretStore resolve() {
        if (type.isEmpty()) {
            if (memoryEnabled) {
                return memory;
            }
            throw new SecretStoreException("Credroster's own secret store is not configured: set "
                    + "CREDROSTER_SECRET_STORE_PLATFORM_TYPE (and its fields)");
        }
        return switch (type) {
            case InMemorySecretStore.TYPE -> {
                if (!memoryEnabled) {
                    throw new SecretStoreException("the in-memory platform secret store is disabled: set "
                            + "credroster.secret-store.memory.enabled=true to use it");
                }
                yield memory;
            }
            default -> {
                SecretStoreBackend backend = backends.get(type);
                if (backend == null) {
                    throw new SecretStoreException("unknown platform secret store type '" + type
                            + "'; use memory, " + String.join(", ", backends.keySet()));
                }
                yield backend.open(configFor(backend));
            }
        };
    }

    /**
     * Builds a backend configuration from the {@code CREDROSTER_SECRET_STORE_*} environment, using the backend's own
     * schema: each field's value, its default, {@code options} and {@code onlyWhen} conditions, and which values are
     * secret. Throws {@link SecretStoreException} naming the environment variable when a required field is missing or a
     * value is not an allowed option.
     */
    SecretStoreBackend.Config configFor(SecretStoreBackend backend) {
        Map<String, String> settings = new LinkedHashMap<>();
        Map<String, String> secrets = new LinkedHashMap<>();
        for (SecretStoreBackend.Field field : backend.fields()) {
            String raw = env.get(envName(field.name()));
            if (field.name().equals("prefix")) {
                settings.put("prefix", namespaced(raw));
                continue;
            }
            String value = raw == null || raw.isBlank() ? field.defaultValue() : raw.trim();
            if (value == null) {
                continue;
            }
            if (!field.options().isEmpty() && !field.options().contains(value)) {
                throw new SecretStoreException(field.label() + " (" + envName(field.name()) + ") must be one of "
                        + field.options());
            }
            if (field.secret()) {
                secrets.put(field.name(), value);
            } else {
                settings.put(field.name(), value);
            }
        }
        for (SecretStoreBackend.Field field : backend.fields()) {
            if (!field.required() || !field.appliesTo(settings)) {
                continue;
            }
            boolean present = field.secret() ? secrets.containsKey(field.name()) : settings.containsKey(field.name());
            if (!present) {
                throw new SecretStoreException(field.label() + " is required: set " + envName(field.name()));
            }
        }
        return new SecretStoreBackend.Config(NO_ORG, settings, secrets);
    }

    /**
     * The backend's prefix for the platform store: the operator's prefix, if any, then {@link #NAMESPACE}, ending in a
     * slash ({@code example-org} → {@code example-org/credroster/}). Key-value stores turn the slashes into path
     * segments; stores whose names cannot hold a slash turn them into dashes ({@code example-org-credroster-}).
     */
    static String namespaced(@Nullable String operatorPrefix) {
        String prefix = operatorPrefix == null ? "" : operatorPrefix.trim().replaceAll("^/+|[/-]+$", "");
        return (prefix.isEmpty() ? "" : prefix + "/") + NAMESPACE + "/";
    }

    /**
     * The environment variable a backend field is read from:
     * {@code secretAccessKey} → {@code CREDROSTER_SECRET_STORE_SECRET_ACCESS_KEY}.
     */
    static String envName(String field) {
        StringBuilder sb = new StringBuilder(ENV_PREFIX);
        for (int i = 0; i < field.length(); i++) {
            char c = field.charAt(i);
            if (i > 0 && Character.isUpperCase(c)) {
                sb.append('_');
            }
            sb.append(Character.toUpperCase(c));
        }
        return sb.toString();
    }
}
