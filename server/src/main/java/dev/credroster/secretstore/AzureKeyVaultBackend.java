package dev.credroster.secretstore;

import dev.credroster.source.OutboundUrlGuard;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.core.type.Argument;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.MediaType;
import io.micronaut.http.MutableHttpRequest;
import io.micronaut.http.client.BlockingHttpClient;
import io.micronaut.http.client.HttpClient;
import io.micronaut.http.client.annotation.Client;
import io.micronaut.http.client.exceptions.HttpClientException;
import io.micronaut.http.client.exceptions.HttpClientResponseException;
import jakarta.inject.Singleton;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Azure Key Vault, through its REST API (secrets, api-version 7.4). One secret per value; Key Vault names allow only
 * letters, digits and dashes, so {@code <prefix><path>} is written with every other character as a dash.
 *
 * <p>Signs in to Microsoft Entra ID with a service principal (client secret), AKS workload identity (the federated
 * token in {@code AZURE_FEDERATED_TOKEN_FILE}), or a VM's managed identity (instance metadata service). Deleting is
 * soft-delete in Key Vault; Credroster then purges the secret when it may, so a revoked value is gone, and leaves it
 * soft-deleted (logged) when it may not.
 */
@Singleton
public class AzureKeyVaultBackend implements SecretStoreBackend {

    private static final Logger LOG = LoggerFactory.getLogger(AzureKeyVaultBackend.class);
    static final String API_VERSION = "api-version=7.4";
    static final String SCOPE = "https://vault.azure.net/.default";
    /** Where a token issued to Credroster's own identity may be sent: Azure's own Key Vault and sign-in hosts. */
    static final List<String> VAULT_SUFFIXES = List.of("vault.azure.net", "vault.azure.cn", "vault.usgovcloudapi.net",
            "vault.microsoftazure.de");
    static final List<String> AUTHORITY_HOSTS = List.of("login.microsoftonline.com", "login.microsoftonline.us",
            "login.chinacloudapi.cn", "login.microsoftonline.de");
    private static final Argument<Map<String, Object>> MAP = Argument.mapOf(String.class, Object.class);

    private final HttpClient http;
    private final OutboundUrlGuard guard;
    private final Clock clock;
    private final AmbientCredentials ambient;
    private final Map<String, Token> tokens = new ConcurrentHashMap<>();
    /** Where the managed identity endpoint is; a setting only so tests can point it elsewhere. */
    private final String imdsEndpoint;
    private final Map<String, String> environment;

    private record Token(String value, Instant renewAt) {
    }

    @jakarta.inject.Inject
    public AzureKeyVaultBackend(@Client HttpClient http, OutboundUrlGuard guard, Clock clock,
                                AmbientCredentials ambient) {
        this(http, guard, clock, ambient, "http://169.254.169.254/metadata/identity/oauth2/token", System.getenv());
    }

    AzureKeyVaultBackend(HttpClient http, OutboundUrlGuard guard, Clock clock, AmbientCredentials ambient,
                         String imdsEndpoint, Map<String, String> environment) {
        this.http = http;
        this.guard = guard;
        this.clock = clock;
        this.ambient = ambient;
        this.imdsEndpoint = imdsEndpoint;
        this.environment = environment;
    }

    @Override
    public String type() {
        return "azure";
    }

    @Override
    public String displayName() {
        return "Azure Key Vault";
    }

    @Override
    public List<Field> fields() {
        return List.of(
                Field.text("vaultUrl", "Vault URL", true, null, "https://my-vault.vault.azure.net"),
                new Field("prefix", "Name prefix", true, false,
                        "Secret names start with this. Letters, digits and dashes.", "credroster-", List.of(),
                        "credroster-", null),
                Field.choice("auth", "Sign in with", List.of("client-secret", "workload-identity", "managed-identity"),
                        "client-secret", "workload-identity: AKS workload identity where Credroster runs. "
                                + "managed-identity: the managed identity of the VM Credroster runs on."),
                Field.text("tenantId", "Tenant id", true, null, null).when("auth", "client-secret"),
                Field.text("clientId", "Client id", true, "The app registration (service principal).", null)
                        .when("auth", "client-secret"),
                Field.secret("clientSecret", "Client secret", true, null).when("auth", "client-secret"),
                Field.text("managedClientId", "Managed identity client id", false,
                        "For a user-assigned identity. Leave empty for the system-assigned one.", null)
                        .when("auth", "managed-identity"),
                new Field("authorityHost", "Authority host", true, false,
                        "Microsoft Entra ID's sign-in host; change only for sovereign clouds.",
                        "https://login.microsoftonline.com", List.of(), "https://login.microsoftonline.com", null),
                Field.choice("purge", "Purge deleted values", List.of("yes", "no"), "yes",
                        "yes: deleted values are purged (needs the purge permission). no: they stay soft-deleted "
                                + "for the vault's retention period."));
    }

    @Override
    public SecretStore open(Config config) {
        String vault = config.setting("vaultUrl", "");
        try {
            guard.check(vault);
        } catch (IllegalArgumentException e) {
            throw new SecretStoreException("the vault URL is not allowed: " + e.getMessage());
        }
        String base = vault.endsWith("/") ? vault.substring(0, vault.length() - 1) : vault;
        BlockingHttpClient client = http.toBlocking();
        String auth = config.setting("auth", "client-secret");
        if (auth.equals("workload-identity") || auth.equals("managed-identity")) {
            // These tokens belong to Credroster's own identity: only the deployment may allow them, and they go only
            // to Azure's own hosts, never to an address an organization typed in.
            ambient.require("Signing in with Credroster's own Azure identity");
            URI vaultUri = URI.create(base);
            boolean local = guard.allowsPrivateHosts();
            if (!local && (!"https".equals(vaultUri.getScheme())
                    || !StoreInputs.hostIn(vaultUri, List.of(), VAULT_SUFFIXES))) {
                throw new SecretStoreException("with " + auth + " the vault URL must be an Azure Key Vault address "
                        + "(for example https://my-vault.vault.azure.net)");
            }
            URI authority = URI.create(config.setting("authorityHost", "https://login.microsoftonline.com"));
            if (!local && auth.equals("workload-identity") && (!"https".equals(authority.getScheme())
                    || !StoreInputs.hostIn(authority, AUTHORITY_HOSTS, List.of()))) {
                throw new SecretStoreException("with workload-identity the authority host must be a Microsoft Entra "
                        + "ID sign-in host");
            }
        }
        Supplier<String> token = switch (auth) {
            case "client-secret" -> () -> clientSecretToken(client, config);
            case "workload-identity" -> () -> workloadIdentityToken(client, config);
            case "managed-identity" -> () -> managedIdentityToken(client, config);
            default -> throw new SecretStoreException("unknown sign-in method " + auth);
        };
        return new AzureStore(client, base, config.setting("prefix", "credroster-"), token,
                config.setting("purge", "yes").equals("yes"));
    }

    // ---- signing in ----

    private String clientSecretToken(BlockingHttpClient client, Config config) {
        String tenant = StoreInputs.identifier(need(config.setting("tenantId", ""), "a tenant id"), "the tenant id");
        String clientId = StoreInputs.identifier(need(config.setting("clientId", ""), "a client id"), "the client id");
        String secret = need(config.secret("clientSecret"), "a client secret");
        return cached("cs|" + tenant + "|" + clientId + "|" + StoreInputs.fingerprint(secret), () ->
                tokenRequest(client, config, tenant, Map.of("grant_type", "client_credentials", "client_id", clientId,
                        "client_secret", secret, "scope", SCOPE)));
    }

    /** AKS workload identity: the pod's federated token is exchanged for an Entra ID token. */
    private String workloadIdentityToken(BlockingHttpClient client, Config config) {
        String file = need(environment.get("AZURE_FEDERATED_TOKEN_FILE"),
                "AZURE_FEDERATED_TOKEN_FILE (workload identity is not set up where Credroster runs)");
        String tenant = StoreInputs.identifier(need(environment.get("AZURE_TENANT_ID"), "AZURE_TENANT_ID"),
                "AZURE_TENANT_ID");
        String clientId = need(environment.get("AZURE_CLIENT_ID"), "AZURE_CLIENT_ID");
        return cached("wi|" + tenant + "|" + clientId, () -> {
            String assertion;
            try {
                assertion = Files.readString(Path.of(file)).trim();
            } catch (IOException e) {
                throw new SecretStoreException("the federated token file could not be read");
            }
            return tokenRequest(client, config, tenant, Map.of("grant_type", "client_credentials",
                    "client_id", clientId, "client_assertion", assertion,
                    "client_assertion_type", "urn:ietf:params:oauth:client-assertion-type:jwt-bearer",
                    "scope", SCOPE));
        });
    }

    /** A VM's managed identity, from the instance metadata service. */
    private String managedIdentityToken(BlockingHttpClient client, Config config) {
        String clientId = config.setting("managedClientId", "");
        if (!clientId.isBlank()) {
            StoreInputs.identifier(clientId, "the managed identity client id");
        }
        return cached("mi|" + clientId, () -> {
            String url = imdsEndpoint + "?api-version=2018-02-01&resource=https://vault.azure.net"
                    + (clientId.isBlank() ? "" : "&client_id=" + clientId);
            try {
                return token(client.retrieve(HttpRequest.GET(url).header("Metadata", "true"), MAP));
            } catch (HttpClientResponseException e) {
                throw new SecretStoreException("the managed identity endpoint answered " + e.getStatus().getCode(), e);
            } catch (HttpClientException e) {
                throw new SecretStoreException("no managed identity endpoint where Credroster runs", e);
            }
        });
    }

    private Token tokenRequest(BlockingHttpClient client, Config config, String tenant, Map<String, String> form) {
        String authority = config.setting("authorityHost", "https://login.microsoftonline.com");
        try {
            guard.check(authority);
        } catch (IllegalArgumentException e) {
            throw new SecretStoreException("the authority host is not allowed: " + e.getMessage());
        }
        String url = (authority.endsWith("/") ? authority.substring(0, authority.length() - 1) : authority)
                + "/" + tenant + "/oauth2/v2.0/token";
        try {
            return token(client.retrieve(HttpRequest.POST(url, form)
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED_TYPE), MAP));
        } catch (HttpClientResponseException e) {
            String why = e.getResponse().getBody(MAP).map(b -> String.valueOf(b.get("error_description")))
                    .map(d -> d.split("\\r?\\n")[0]).orElse("status " + e.getStatus().getCode());
            throw new SecretStoreException("signing in to Microsoft Entra ID failed: " + why, e);
        } catch (HttpClientException e) {
            throw new SecretStoreException("Microsoft Entra ID could not be reached", e);
        }
    }

    private Token token(Map<String, Object> body) {
        Object value = body.get("access_token");
        if (value == null) {
            throw new SecretStoreException("Microsoft Entra ID returned no access token");
        }
        long expiresIn = body.get("expires_in") == null ? 300 : Long.parseLong(String.valueOf(body.get("expires_in")));
        return new Token(value.toString(), clock.instant().plusSeconds(Math.max(30, expiresIn - 120)));
    }

    private String cached(String key, Supplier<Token> fetch) {
        Token token = tokens.get(key);
        if (token == null || !token.renewAt().isAfter(clock.instant())) {
            token = fetch.get();
            tokens.put(key, token);
            Instant now = clock.instant();
            tokens.values().removeIf(t -> !t.renewAt().isAfter(now));
        }
        return token.value();
    }

    private static String need(@Nullable String value, String what) {
        if (value == null || value.isBlank()) {
            throw new SecretStoreException(what + " is required");
        }
        return value;
    }

    /** Key Vault names: letters, digits and dashes, at most 127. */
    static String secretName(String prefix, String path) {
        String name = (prefix + path).replaceAll("[^0-9A-Za-z-]", "-");
        if (name.length() > 127) {
            throw new SecretStoreException("the secret name would be longer than Key Vault allows");
        }
        return name;
    }

    // ---- the store ----

    record AzureStore(BlockingHttpClient client, String base, String prefix, Supplier<String> token, boolean purge)
            implements SecretStore {

        @Override
        public String type() {
            return "azure";
        }

        @Override
        public void put(String path, SecretValue value) {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("value", value.reveal());
            body.put("tags", Map.of("managed-by", "credroster"));
            try {
                client.exchange(auth(HttpRequest.PUT(url("secrets", path), body)));
            } catch (HttpClientResponseException e) {
                throw failure("write", e);
            } catch (HttpClientException e) {
                throw new SecretStoreException("Azure Key Vault could not be reached", e);
            }
        }

        @Override
        public Optional<SecretValue> get(String path) {
            try {
                Map<String, Object> body = client.retrieve(auth(HttpRequest.GET(url("secrets", path))), MAP);
                return Optional.ofNullable(body.get("value")).map(v -> SecretValue.of(v.toString()));
            } catch (HttpClientResponseException e) {
                if (e.getStatus() == HttpStatus.NOT_FOUND) {
                    return Optional.empty();
                }
                throw failure("read", e);
            } catch (HttpClientException e) {
                throw new SecretStoreException("Azure Key Vault could not be reached", e);
            }
        }

        @Override
        public void delete(String path) {
            try {
                client.exchange(auth(HttpRequest.DELETE(url("secrets", path))));
            } catch (HttpClientResponseException e) {
                if (e.getStatus() != HttpStatus.NOT_FOUND) {
                    throw failure("delete", e);
                }
                return;
            } catch (HttpClientException e) {
                throw new SecretStoreException("Azure Key Vault could not be reached", e);
            }
            if (purge) {
                purge(path);
            }
        }

        /**
         * Purges a soft-deleted secret. Deleting finishes in the background, so a purge right after can be refused
         * as still in progress (409); it is retried for a few seconds. Without the purge permission the secret stays
         * soft-deleted, which is logged rather than failing the deletion.
         */
        private void purge(String path) {
            for (int attempt = 0; attempt < 10; attempt++) {
                try {
                    client.exchange(auth(HttpRequest.DELETE(url("deletedsecrets", path))));
                    return;
                } catch (HttpClientResponseException e) {
                    if (e.getStatus() == HttpStatus.CONFLICT || e.getStatus() == HttpStatus.NOT_FOUND) {
                        sleep();
                        continue;
                    }
                    LOG.warn("Azure Key Vault: {} was deleted but not purged ({}); it stays soft-deleted",
                            secretName(prefix, path), e.getStatus().getCode());
                    return;
                } catch (HttpClientException e) {
                    LOG.warn("Azure Key Vault: {} was deleted but could not be purged: {}", secretName(prefix, path),
                            e.getMessage());
                    return;
                }
            }
            LOG.warn("Azure Key Vault: {} was deleted but purging it did not finish", secretName(prefix, path));
        }

        private static void sleep() {
            try {
                Thread.sleep(500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }

        private <T> MutableHttpRequest<T> auth(MutableHttpRequest<T> request) {
            return request.bearerAuth(token.get());
        }

        private String url(String collection, String path) {
            return base + "/" + collection + "/" + secretName(prefix, path) + "?" + API_VERSION;
        }

        private static SecretStoreException failure(String action, HttpClientResponseException e) {
            String why = e.getResponse().getBody(MAP)
                    .map(b -> b.get("error") instanceof Map<?, ?> err ? String.valueOf(err.get("message")) : null)
                    .orElse("status " + e.getStatus().getCode());
            return new SecretStoreException("Azure Key Vault " + action + " failed: " + why, e);
        }
    }
}
