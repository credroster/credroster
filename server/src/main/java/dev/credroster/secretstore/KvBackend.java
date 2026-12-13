package dev.credroster.secretstore;

import dev.credroster.source.OutboundUrlGuard;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.core.type.Argument;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.MutableHttpRequest;
import io.micronaut.http.client.BlockingHttpClient;
import io.micronaut.http.client.HttpClient;
import io.micronaut.http.client.exceptions.HttpClientException;
import io.micronaut.http.client.exceptions.HttpClientResponseException;

import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * A KV version 2 secrets engine, as HashiCorp Vault and OpenBao both serve it. Signs in with a token, or with AppRole
 * (role id and secret id, exchanged for a token that is reused until shortly before it expires). Vault Enterprise and
 * HCP Vault namespaces are sent as {@code X-Vault-Namespace}. Values are written under {@code <mount>/<prefix>/<path>}.
 */
public abstract class KvBackend implements SecretStoreBackend {

    private static final Argument<Map<String, Object>> MAP = Argument.mapOf(String.class, Object.class);

    private final HttpClient http;
    private final OutboundUrlGuard guard;
    private final Clock clock;
    private final Map<String, CachedToken> tokens = new ConcurrentHashMap<>();

    private record CachedToken(String token, Instant renewAt) {
    }

    protected KvBackend(HttpClient http, OutboundUrlGuard guard, Clock clock) {
        this.http = http;
        this.guard = guard;
        this.clock = clock;
    }

    /** Whether to ask for a namespace (Vault Enterprise and HCP Vault). */
    protected abstract boolean namespaces();

    @Override
    public List<Field> fields() {
        List<Field> fields = new ArrayList<>();
        fields.add(Field.text("address", "Address", true, "Where Credroster reaches it, e.g. https://vault.example.com:8200",
                "https://vault.example.com:8200"));
        if (namespaces()) {
            fields.add(Field.text("namespace", "Namespace", false,
                    "Vault Enterprise and HCP Vault only, e.g. admin. Leave empty otherwise.", null));
        }
        fields.add(new Field("mount", "KV mount", true, false, "A KV version 2 secrets engine.", "secret", List.of(),
                "secret", null));
        fields.add(new Field("prefix", "Path prefix", true, false, "Values are written under this path in the mount.",
                "credroster", List.of(), "credroster", null));
        fields.add(Field.choice("auth", "Sign in with", List.of("token", "approle"), "token", null));
        fields.add(Field.secret("token", "Token", true,
                "Needs create, read, update and delete on the prefix (data and metadata paths).").when("auth", "token"));
        fields.add(Field.text("roleId", "AppRole role id", true, null, null).when("auth", "approle"));
        fields.add(Field.secret("secretId", "AppRole secret id", true, null).when("auth", "approle"));
        fields.add(new Field("approleMount", "AppRole mount", true, false, null, "approle", List.of(), "approle",
                "auth=approle"));
        return fields;
    }

    @Override
    public SecretStore open(Config config) {
        String address = config.setting("address", "");
        try {
            guard.check(address);
        } catch (IllegalArgumentException e) {
            throw new SecretStoreException("the address is not allowed: " + e.getMessage());
        }
        String base = address.endsWith("/") ? address.substring(0, address.length() - 1) : address;
        String namespace = StoreInputs.path(trimSlashes(namespaces() ? config.setting("namespace", "") : ""),
                "the namespace");
        String mount = StoreInputs.path(trimSlashes(config.setting("mount", "secret")), "the mount");
        String prefix = StoreInputs.path(trimSlashes(config.setting("prefix", "credroster")), "the path prefix");
        BlockingHttpClient client = http.toBlocking();
        Supplier<String> token = config.setting("auth", "token").equals("approle")
                ? () -> appRoleToken(client, base, namespace, config)
                : () -> required(config.secret("token"), "a token");
        return new KvStore(type(), displayName(), client, base, namespace, mount, prefix, token);
    }

    private String appRoleToken(BlockingHttpClient client, String base, String namespace, Config config) {
        String roleId = required(config.setting("roleId", ""), "an AppRole role id");
        String secretId = required(config.secret("secretId"), "an AppRole secret id");
        String key = base + "|" + namespace + "|" + roleId + "|" + StoreInputs.fingerprint(secretId);
        CachedToken cached = tokens.get(key);
        if (cached != null && cached.renewAt().isAfter(clock.instant())) {
            return cached.token();
        }
        String mount = StoreInputs.path(trimSlashes(config.setting("approleMount", "approle")), "the AppRole mount");
        try {
            MutableHttpRequest<?> login = HttpRequest.POST(base + "/v1/auth/" + mount + "/login",
                    Map.of("role_id", roleId, "secret_id", secretId));
            if (!namespace.isBlank()) {
                login = login.header("X-Vault-Namespace", namespace);
            }
            Map<String, Object> body = client.retrieve(login, MAP);
            if (!(body.get("auth") instanceof Map<?, ?> auth) || !(auth.get("client_token") instanceof String t)) {
                throw new SecretStoreException(displayName() + " AppRole sign-in returned no token");
            }
            long lease = auth.get("lease_duration") instanceof Number n ? n.longValue() : 300;
            // Renew a little before the lease runs out (and at least every 5 minutes for short leases).
            Instant renewAt = clock.instant().plusSeconds(Math.max(30, Math.min(lease - 60, lease * 3 / 4)));
            tokens.put(key, new CachedToken(t, renewAt));
            tokens.values().removeIf(c -> !c.renewAt().isAfter(clock.instant()));
            return t;
        } catch (HttpClientResponseException e) {
            throw new SecretStoreException(displayName() + " AppRole sign-in failed with status "
                    + e.getStatus().getCode(), e);
        } catch (HttpClientException e) {
            throw new SecretStoreException(displayName() + " could not be reached", e);
        }
    }

    private static String required(@Nullable String value, String what) {
        if (value == null || value.isBlank()) {
            throw new SecretStoreException(what + " is required");
        }
        return value;
    }

    private static String trimSlashes(String value) {
        return value.replaceAll("^/+|/+$", "");
    }

    /** The store itself: KV v2 reads, writes and deletes (all versions) under the prefix. */
    static final class KvStore implements SecretStore {
        private final String type;
        private final String name;
        private final BlockingHttpClient client;
        private final String base;
        private final String namespace;
        private final String mount;
        private final String prefix;
        private final Supplier<String> token;

        KvStore(String type, String name, BlockingHttpClient client, String base, String namespace, String mount,
                String prefix, Supplier<String> token) {
            this.type = type;
            this.name = name;
            this.client = client;
            this.base = base;
            this.namespace = namespace;
            this.mount = mount;
            this.prefix = prefix;
            this.token = token;
        }

        @Override
        public String type() {
            return type;
        }

        @Override
        public void put(String path, SecretValue value) {
            try {
                client.exchange(auth(HttpRequest.POST(uri("data", path), Map.of("data", Map.of("value",
                        value.reveal())))));
            } catch (HttpClientResponseException e) {
                throw new SecretStoreException(name + " write failed with status " + e.getStatus().getCode(), e);
            } catch (HttpClientException e) {
                throw new SecretStoreException(name + " could not be reached", e);
            }
        }

        @Override
        @SuppressWarnings("unchecked")
        public Optional<SecretValue> get(String path) {
            try {
                Map<String, Object> body = client.retrieve(auth(HttpRequest.GET(uri("data", path))), MAP);
                if (body.get("data") instanceof Map<?, ?> outer
                        && ((Map<String, Object>) outer).get("data") instanceof Map<?, ?> inner
                        && inner.get("value") instanceof String s) {
                    return Optional.of(SecretValue.of(s));
                }
                return Optional.empty();
            } catch (HttpClientResponseException e) {
                if (e.getStatus() == HttpStatus.NOT_FOUND) {
                    return Optional.empty();
                }
                throw new SecretStoreException(name + " read failed with status " + e.getStatus().getCode(), e);
            } catch (HttpClientException e) {
                throw new SecretStoreException(name + " could not be reached", e);
            }
        }

        @Override
        public void delete(String path) {
            try {
                // The metadata endpoint removes the key and all of its versions.
                client.exchange(auth(HttpRequest.DELETE(uri("metadata", path).toString())));
            } catch (HttpClientResponseException e) {
                if (e.getStatus() != HttpStatus.NOT_FOUND) {
                    throw new SecretStoreException(name + " delete failed with status " + e.getStatus().getCode(), e);
                }
            } catch (HttpClientException e) {
                throw new SecretStoreException(name + " could not be reached", e);
            }
        }

        private <T> MutableHttpRequest<T> auth(MutableHttpRequest<T> request) {
            request.header("X-Vault-Token", token.get());
            if (!namespace.isBlank()) {
                request.header("X-Vault-Namespace", namespace);
            }
            return request;
        }

        private URI uri(String kind, String path) {
            return URI.create(base + "/v1/" + mount + "/" + kind + "/" + (prefix.isEmpty() ? "" : prefix + "/") + path);
        }
    }
}
