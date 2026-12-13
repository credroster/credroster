package dev.credroster.secretstore;

import io.micronaut.core.annotation.Nullable;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * A kind of secret store an organization can keep its credential values in (AWS Secrets Manager, Azure Key Vault...).
 * A backend describes its settings, so the Settings page can ask for them, and opens a {@link SecretStore} from them.
 * Values are referenced as {@code <type>:<path>}; the backend maps paths to names its service allows.
 */
public interface SecretStoreBackend {

    /** Stable type: the prefix of value references and the organization's store type, e.g. {@code aws}. */
    String type();

    String displayName();

    /** The settings to ask for. Secret ones are kept in Credroster's own secret store and never shown again. */
    List<Field> fields();

    /**
     * Opens the store for an organization. Settings and secrets are as saved (required ones present); throws
     * {@link SecretStoreException} with a message an admin can act on when the store cannot be used.
     */
    SecretStore open(Config config);

    /**
     * @param name         key in settings or secrets
     * @param secret       kept in Credroster's own secret store; the API says only whether it is set
     * @param options      allowed values, for a choice; empty for free text
     * @param defaultValue used when the field is left empty
     * @param onlyWhen     {@code setting=value}: the field applies (is shown and required) only when another setting
     *                     has that value, e.g. {@code auth=client-secret}; null when it always applies
     */
    record Field(String name, String label, boolean required, boolean secret, @Nullable String description,
                 @Nullable String placeholder, List<String> options, @Nullable String defaultValue,
                 @Nullable String onlyWhen) {

        public static Field text(String name, String label, boolean required, @Nullable String description,
                                 @Nullable String placeholder) {
            return new Field(name, label, required, false, description, placeholder, List.of(), null, null);
        }

        public static Field secret(String name, String label, boolean required, @Nullable String description) {
            return new Field(name, label, required, true, description, null, List.of(), null, null);
        }

        public static Field choice(String name, String label, List<String> options, String defaultValue,
                                   @Nullable String description) {
            return new Field(name, label, true, false, description, null, options, defaultValue, null);
        }

        /** This field applies only when {@code setting} is {@code value}. */
        public Field when(String setting, String value) {
            return new Field(name, label, required, secret, description, placeholder, options, defaultValue,
                    setting + "=" + value);
        }

        /** Whether the field applies with these settings. */
        public boolean appliesTo(java.util.Map<String, String> settings) {
            if (onlyWhen == null) {
                return true;
            }
            int eq = onlyWhen.indexOf('=');
            return onlyWhen.substring(eq + 1).equals(settings.get(onlyWhen.substring(0, eq)));
        }
    }

    /** What a backend opens a store from. */
    record Config(UUID organizationId, Map<String, String> settings, Map<String, String> secrets) {

        public String setting(String name, String fallback) {
            String v = settings.get(name);
            return v == null || v.isBlank() ? fallback : v.trim();
        }

        @Nullable
        public String secret(String name) {
            String v = secrets.get(name);
            return v == null || v.isBlank() ? null : v;
        }
    }
}
