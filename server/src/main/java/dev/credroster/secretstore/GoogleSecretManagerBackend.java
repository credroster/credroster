package dev.credroster.secretstore;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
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
import io.micronaut.serde.ObjectMapper;
import jakarta.inject.Singleton;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Google Secret Manager, through its REST API (v1). One secret per value, labelled {@code managed-by=credroster}, with
 * automatic replication; the value is the latest version. Secret ids allow letters, digits, dashes and underscores, so
 * {@code <prefix><path>} is written with every other character as a dash. Deleting removes the secret and all versions.
 *
 * <p>Signs in with a service account key (a JWT signed with the key, exchanged at Google's token endpoint) or with the
 * metadata server where Credroster runs (GKE workload identity, Compute Engine, Cloud Run).
 */
@Singleton
public class GoogleSecretManagerBackend implements SecretStoreBackend {

    static final String SCOPE = "https://www.googleapis.com/auth/cloud-platform";
    private static final Argument<Map<String, Object>> MAP = Argument.mapOf(String.class, Object.class);

    private final HttpClient http;
    private final OutboundUrlGuard guard;
    private final ObjectMapper json;
    private final Clock clock;
    private final AmbientCredentials ambient;
    private final String metadataEndpoint;
    private final Map<String, Token> tokens = new ConcurrentHashMap<>();

    private record Token(String value, Instant renewAt) {
    }

    @jakarta.inject.Inject
    public GoogleSecretManagerBackend(@Client HttpClient http, OutboundUrlGuard guard, ObjectMapper json, Clock clock,
                                      AmbientCredentials ambient) {
        this(http, guard, json, clock, ambient,
                "http://metadata.google.internal/computeMetadata/v1/instance/service-accounts/default/token");
    }

    GoogleSecretManagerBackend(HttpClient http, OutboundUrlGuard guard, ObjectMapper json, Clock clock,
                               AmbientCredentials ambient, String metadataEndpoint) {
        this.ambient = ambient;
        this.http = http;
        this.guard = guard;
        this.json = json;
        this.clock = clock;
        this.metadataEndpoint = metadataEndpoint;
    }

    @Override
    public String type() {
        return "gcp";
    }

    @Override
    public String displayName() {
        return "Google Secret Manager";
    }

    @Override
    public List<Field> fields() {
        return List.of(
                Field.text("projectId", "Project id", true, null, "my-project"),
                new Field("prefix", "Secret id prefix", true, false,
                        "Secret ids start with this. Letters, digits, dashes and underscores.", "credroster-",
                        List.of(), "credroster-", null),
                Field.choice("auth", "Sign in with", List.of("service-account-key", "metadata"),
                        "service-account-key", "metadata: the service account where Credroster runs (GKE workload "
                                + "identity, Compute Engine, Cloud Run)."),
                Field.secret("serviceAccountKey", "Service account key (JSON)", true,
                        "The JSON key file's contents.").when("auth", "service-account-key"),
                new Field("endpoint", "API endpoint", true, false,
                        "Change only for a regional endpoint, e.g. https://secretmanager.europe-west1.rep.googleapis.com",
                        "https://secretmanager.googleapis.com", List.of(), "https://secretmanager.googleapis.com",
                        null));
    }

    @Override
    public SecretStore open(Config config) {
        String project = config.setting("projectId", "");
        if (project.isBlank()) {
            throw new SecretStoreException("a project id is required");
        }
        StoreInputs.identifier(project, "the project id");
        String endpoint = config.setting("endpoint", "https://secretmanager.googleapis.com");
        try {
            guard.check(endpoint);
        } catch (IllegalArgumentException e) {
            throw new SecretStoreException("the API endpoint is not allowed: " + e.getMessage());
        }
        String base = (endpoint.endsWith("/") ? endpoint.substring(0, endpoint.length() - 1) : endpoint)
                + "/v1/projects/" + project + "/secrets";
        BlockingHttpClient client = http.toBlocking();
        boolean metadata = config.setting("auth", "service-account-key").equals("metadata");
        if (metadata) {
            // The metadata server's token is Credroster's own: only the deployment may allow it, and it goes only to
            // Google's Secret Manager hosts, never to an address an organization typed in.
            ambient.require("Signing in with Credroster's own Google service account");
            URI uri = URI.create(endpoint);
            if (!guard.allowsPrivateHosts() && (!"https".equals(uri.getScheme()) || !(StoreInputs.hostIn(uri, List.of("secretmanager.googleapis.com"),
                    List.of()) || uri.getHost().matches("secretmanager\\.[a-z0-9-]+\\.rep\\.googleapis\\.com")))) {
                throw new SecretStoreException("with metadata sign-in the API endpoint must be a Google Secret "
                        + "Manager address (https://secretmanager.googleapis.com or a regional endpoint)");
            }
        }
        Supplier<String> token = metadata
                ? () -> metadataToken(client)
                : () -> serviceAccountToken(client, config);
        return new GoogleStore(client, base, config.setting("prefix", "credroster-"), token);
    }

    // ---- signing in ----

    @SuppressWarnings("unchecked")
    private String serviceAccountToken(BlockingHttpClient client, Config config) {
        String keyJson = config.secret("serviceAccountKey");
        if (keyJson == null) {
            throw new SecretStoreException("a service account key is required");
        }
        Map<String, Object> key;
        try {
            key = json.readValue(keyJson, Map.class);
        } catch (IOException | RuntimeException e) {
            throw new SecretStoreException("the service account key is not valid JSON");
        }
        String email = String.valueOf(key.get("client_email"));
        String tokenUri = key.get("token_uri") == null ? "https://oauth2.googleapis.com/token"
                : key.get("token_uri").toString();
        Object pem = key.get("private_key");
        if (pem == null || key.get("client_email") == null) {
            throw new SecretStoreException("the service account key has no client_email or private_key");
        }
        try {
            guard.check(tokenUri);
        } catch (IllegalArgumentException e) {
            throw new SecretStoreException("the key's token_uri is not allowed: " + e.getMessage());
        }
        return cached("sa|" + email + "|" + StoreInputs.fingerprint(keyJson), () -> {
            String assertion = assertion(email, tokenUri, pem.toString(), key.get("private_key_id"));
            try {
                return token(client.retrieve(HttpRequest.POST(tokenUri, Map.of(
                                "grant_type", "urn:ietf:params:oauth:grant-type:jwt-bearer", "assertion", assertion))
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED_TYPE), MAP));
            } catch (HttpClientResponseException e) {
                String why = e.getResponse().getBody(MAP).map(b -> String.valueOf(b.get("error_description")))
                        .orElse("status " + e.getStatus().getCode());
                throw new SecretStoreException("signing in to Google failed: " + why, e);
            } catch (HttpClientException e) {
                throw new SecretStoreException("Google's token endpoint could not be reached", e);
            }
        });
    }

    /** The JWT a service account signs to ask for an access token. */
    private String assertion(String email, String tokenUri, String pem, @Nullable Object keyId) {
        try {
            // Google's keys are PKCS#8 PEM ("BEGIN PRIVATE KEY"); the JDK reads them without extra libraries.
            String base64 = pem.replaceAll("-----(BEGIN|END) PRIVATE KEY-----", "").replaceAll("\\s", "");
            java.security.PrivateKey key = java.security.KeyFactory.getInstance("RSA").generatePrivate(
                    new java.security.spec.PKCS8EncodedKeySpec(Base64.getDecoder().decode(base64)));
            Instant now = clock.instant();
            SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256)
                    .keyID(keyId == null ? null : keyId.toString()).build(),
                    new JWTClaimsSet.Builder().issuer(email).audience(tokenUri).claim("scope", SCOPE)
                            .issueTime(Date.from(now)).expirationTime(Date.from(now.plusSeconds(3600))).build());
            jwt.sign(new RSASSASigner(key));
            return jwt.serialize();
        } catch (JOSEException | java.security.GeneralSecurityException | RuntimeException e) {
            throw new SecretStoreException("the service account key's private_key could not be used");
        }
    }

    private String metadataToken(BlockingHttpClient client) {
        return cached("metadata", () -> {
            try {
                return token(client.retrieve(HttpRequest.GET(metadataEndpoint).header("Metadata-Flavor", "Google"),
                        MAP));
            } catch (HttpClientResponseException e) {
                throw new SecretStoreException("the metadata server answered " + e.getStatus().getCode(), e);
            } catch (HttpClientException e) {
                throw new SecretStoreException("no metadata server where Credroster runs", e);
            }
        });
    }

    private Token token(Map<String, Object> body) {
        Object value = body.get("access_token");
        if (value == null) {
            throw new SecretStoreException("Google returned no access token");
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

    /** Secret ids: letters, digits, dashes and underscores, at most 255. */
    static String secretId(String prefix, String path) {
        String id = (prefix + path).replaceAll("[^0-9A-Za-z_-]", "-");
        if (id.length() > 255) {
            throw new SecretStoreException("the secret id would be longer than Secret Manager allows");
        }
        return id;
    }

    // ---- the store ----

    record GoogleStore(BlockingHttpClient client, String base, String prefix, Supplier<String> token)
            implements SecretStore {

        @Override
        public String type() {
            return "gcp";
        }

        @Override
        public void put(String path, SecretValue value) {
            String id = secretId(prefix, path);
            try {
                client.exchange(auth(HttpRequest.POST(base + "?secretId=" + id, Map.of(
                        "replication", Map.of("automatic", Map.of()), "labels", Map.of("managed-by", "credroster")))));
            } catch (HttpClientResponseException e) {
                if (e.getStatus() != HttpStatus.CONFLICT) {
                    throw failure("write", e);
                }
                // It already exists: a new version below.
            } catch (HttpClientException e) {
                throw new SecretStoreException("Google Secret Manager could not be reached", e);
            }
            try {
                String data = Base64.getEncoder().encodeToString(value.reveal().getBytes(StandardCharsets.UTF_8));
                client.exchange(auth(HttpRequest.POST(base + "/" + id + ":addVersion",
                        Map.of("payload", Map.of("data", data)))));
            } catch (HttpClientResponseException e) {
                throw failure("write", e);
            } catch (HttpClientException e) {
                throw new SecretStoreException("Google Secret Manager could not be reached", e);
            }
        }

        @Override
        public Optional<SecretValue> get(String path) {
            try {
                Map<String, Object> body = client.retrieve(auth(HttpRequest.GET(base + "/" + secretId(prefix, path)
                        + "/versions/latest:access")), MAP);
                if (body.get("payload") instanceof Map<?, ?> payload && payload.get("data") != null) {
                    return Optional.of(SecretValue.of(new String(Base64.getDecoder().decode(
                            payload.get("data").toString()), StandardCharsets.UTF_8)));
                }
                return Optional.empty();
            } catch (HttpClientResponseException e) {
                if (e.getStatus() == HttpStatus.NOT_FOUND) {
                    return Optional.empty();
                }
                throw failure("read", e);
            } catch (HttpClientException e) {
                throw new SecretStoreException("Google Secret Manager could not be reached", e);
            }
        }

        @Override
        public void delete(String path) {
            try {
                client.exchange(auth(HttpRequest.DELETE(base + "/" + secretId(prefix, path))));
            } catch (HttpClientResponseException e) {
                if (e.getStatus() != HttpStatus.NOT_FOUND) {
                    throw failure("delete", e);
                }
            } catch (HttpClientException e) {
                throw new SecretStoreException("Google Secret Manager could not be reached", e);
            }
        }

        private <T> MutableHttpRequest<T> auth(MutableHttpRequest<T> request) {
            return request.bearerAuth(token.get());
        }

        private static SecretStoreException failure(String action, HttpClientResponseException e) {
            String why = e.getResponse().getBody(MAP)
                    .map(b -> b.get("error") instanceof Map<?, ?> err ? String.valueOf(err.get("message")) : null)
                    .orElse("status " + e.getStatus().getCode());
            return new SecretStoreException("Google Secret Manager " + action + " failed: " + why, e);
        }
    }
}
