package dev.credroster.secretstore;

import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import dev.credroster.source.OutboundUrlGuard;
import io.micronaut.http.client.HttpClient;
import io.micronaut.http.client.annotation.Client;
import io.micronaut.serde.ObjectMapper;
import io.micronaut.test.extensions.junit5.annotation.MicronautTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The Google Secret Manager backend against a stand-in for Google's token endpoint, metadata server and Secret Manager
 * API that follows their documented behaviour (there is no official emulator). Not a substitute for a real project.
 */
@MicronautTest(transactional = false)
class GoogleSecretManagerBackendTest {

    @Inject @Client HttpClient http;
    @Inject ObjectMapper json;

    HttpServer server;
    RSAKey key;
    final Map<String, String> secrets = new ConcurrentHashMap<>();
    final List<String> requests = new ArrayList<>();
    final List<String> assertions = new ArrayList<>();

    @BeforeEach
    void start() throws Exception {
        key = new RSAKeyGenerator(2048).keyID("key-1").generate();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", this::handle);
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    String serviceAccountKey() throws Exception {
        String pem = "-----BEGIN PRIVATE KEY-----\n" + Base64.getMimeEncoder().encodeToString(
                key.toPrivateKey().getEncoded()) + "\n-----END PRIVATE KEY-----\n";
        return json.writeValueAsString(Map.of("type", "service_account", "project_id", "p1", "private_key_id", "key-1",
                "private_key", pem, "client_email", "credroster@p1.iam.gserviceaccount.com", "token_uri",
                url() + "/token"));
    }

    private void handle(HttpExchange ex) throws IOException {
        String method = ex.getRequestMethod();
        String path = ex.getRequestURI().getPath();
        String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        synchronized (requests) {
            requests.add(method + " " + ex.getRequestURI());
        }
        if (path.equals("/token")) {
            Map<String, String> form = new HashMap<>();
            for (String pair : body.split("&")) {
                String[] kv = pair.split("=", 2);
                form.put(kv[0], URLDecoder.decode(kv[1], StandardCharsets.UTF_8));
            }
            try {
                SignedJWT jwt = SignedJWT.parse(form.get("assertion"));
                boolean ok = form.get("grant_type").equals("urn:ietf:params:oauth:grant-type:jwt-bearer")
                        && jwt.verify(new RSASSAVerifier(key.toRSAPublicKey()))
                        && jwt.getJWTClaimsSet().getIssuer().equals("credroster@p1.iam.gserviceaccount.com")
                        && jwt.getJWTClaimsSet().getAudience().contains(url() + "/token")
                        && "https://www.googleapis.com/auth/cloud-platform".equals(jwt.getJWTClaimsSet().getClaim("scope"));
                assertions.add(form.get("assertion"));
                reply(ex, ok ? 200 : 400, ok ? "{\"access_token\":\"g-token\",\"expires_in\":3599}"
                        : "{\"error\":\"invalid_grant\",\"error_description\":\"Invalid JWT Signature.\"}");
            } catch (Exception e) {
                reply(ex, 400, "{\"error\":\"invalid_grant\",\"error_description\":\"Invalid JWT Signature.\"}");
            }
            return;
        }
        if (path.equals("/computeMetadata/v1/instance/service-accounts/default/token")) {
            boolean ok = "Google".equals(ex.getRequestHeaders().getFirst("Metadata-Flavor"));
            reply(ex, ok ? 200 : 403, ok ? "{\"access_token\":\"m-token\",\"expires_in\":3599}" : "{}");
            return;
        }
        String auth = ex.getRequestHeaders().getFirst("Authorization");
        if (!"Bearer g-token".equals(auth) && !"Bearer m-token".equals(auth)) {
            reply(ex, 401, "{\"error\":{\"code\":401,\"message\":\"Request had invalid authentication credentials.\"}}");
            return;
        }
        Matcher create = Pattern.compile("^/v1/projects/p1/secrets$").matcher(path);
        Matcher one = Pattern.compile("^/v1/projects/p1/secrets/([A-Za-z0-9_-]+)(:addVersion|/versions/latest:access)?$")
                .matcher(path);
        if (create.matches() && method.equals("POST")) {
            String id = ex.getRequestURI().getQuery().replace("secretId=", "");
            if (!id.matches("[A-Za-z0-9_-]{1,255}")) {
                reply(ex, 400, "{\"error\":{\"code\":400,\"message\":\"Invalid secret id\"}}");
            } else if (secrets.containsKey(id)) {
                reply(ex, 409, "{\"error\":{\"code\":409,\"message\":\"Secret already exists\"}}");
            } else {
                secrets.put(id, "");
                reply(ex, 200, "{\"name\":\"projects/p1/secrets/" + id + "\"}");
            }
        } else if (one.matches()) {
            String id = one.group(1);
            String action = one.group(2);
            if (!secrets.containsKey(id)) {
                reply(ex, 404, "{\"error\":{\"code\":404,\"message\":\"Secret [" + id + "] not found\"}}");
            } else if (":addVersion".equals(action) && method.equals("POST")) {
                Matcher data = Pattern.compile("\"data\":\"([^\"]*)\"").matcher(body);
                secrets.put(id, data.find() ? data.group(1) : "");
                reply(ex, 200, "{\"name\":\"projects/p1/secrets/" + id + "/versions/1\"}");
            } else if ("/versions/latest:access".equals(action) && method.equals("GET")) {
                reply(ex, 200, "{\"payload\":{\"data\":\"" + secrets.get(id) + "\"}}");
            } else if (action == null && method.equals("DELETE")) {
                secrets.remove(id);
                reply(ex, 200, "{}");
            } else {
                reply(ex, 405, "{}");
            }
        } else {
            reply(ex, 404, "{\"error\":{\"code\":404,\"message\":\"no such path\"}}");
        }
    }

    private static void reply(HttpExchange ex, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", "application/json");
        ex.sendResponseHeaders(status, bytes.length);
        ex.getResponseBody().write(bytes);
        ex.close();
    }

    GoogleSecretManagerBackend backend() {
        return new GoogleSecretManagerBackend(http, new OutboundUrlGuard(true), json, Clock.systemUTC(),
                new AmbientCredentials(true), url() + "/computeMetadata/v1/instance/service-accounts/default/token");
    }

    SecretStoreBackend.Config keyConfig(String keyJson) {
        return new SecretStoreBackend.Config(UUID.randomUUID(), Map.of("projectId", "p1", "endpoint", url(),
                "auth", "service-account-key", "prefix", "credroster-"), Map.of("serviceAccountKey", keyJson));
    }

    @Test
    void writesReadsAndDeletesWithAServiceAccountKey() throws Exception {
        SecretStore store = backend().open(keyConfig(serviceAccountKey()));
        String id = UUID.randomUUID().toString();
        store.put("credentials/" + id, SecretValue.of("kept-in-google"));
        assertTrue(secrets.containsKey("credroster-credentials-" + id), "slashes become dashes");
        assertEquals("kept-in-google", store.get("credentials/" + id).orElseThrow().reveal());

        store.put("credentials/" + id, SecretValue.of("second version"));
        assertEquals("second version", store.get("credentials/" + id).orElseThrow().reveal(),
                "writing again adds a version");

        store.delete("credentials/" + id);
        assertTrue(store.get("credentials/" + id).isEmpty());
        assertEquals(1, assertions.size(), "the access token is reused");
        assertTrue(requests.stream().anyMatch(r -> r.startsWith("POST /v1/projects/p1/secrets?secretId=credroster-")));
    }

    @Test
    void theMetadataServerSignsInWhereCredrosterRuns() {
        SecretStore store = backend().open(new SecretStoreBackend.Config(UUID.randomUUID(), Map.of("projectId", "p1",
                "endpoint", url(), "auth", "metadata"), Map.of()));
        store.put("credentials/m", SecretValue.of("via-metadata"));
        assertEquals("via-metadata", store.get("credentials/m").orElseThrow().reveal());
    }

    @Test
    void badKeysAndRefusalsSayWhy() throws Exception {
        assertEquals("the service account key is not valid JSON", assertThrows(SecretStoreException.class,
                () -> backend().open(keyConfig("not json")).put("credentials/a", SecretValue.of("v"))).getMessage());

        RSAKey other = new RSAKeyGenerator(2048).generate();
        String forged = serviceAccountKey().replace(
                Base64.getMimeEncoder().encodeToString(key.toPrivateKey().getEncoded()).replace("\r\n", "\\r\\n"),
                Base64.getMimeEncoder().encodeToString(other.toPrivateKey().getEncoded()).replace("\r\n", "\\r\\n"));
        SecretStoreException refused = assertThrows(SecretStoreException.class,
                () -> backend().open(keyConfig(forged)).put("credentials/a", SecretValue.of("v")));
        assertEquals("signing in to Google failed: Invalid JWT Signature.", refused.getMessage());

        SecretStoreException noProject = assertThrows(SecretStoreException.class, () -> backend().open(
                new SecretStoreBackend.Config(UUID.randomUUID(), Map.of(), Map.of())));
        assertTrue(noProject.getMessage().contains("project id"));
    }
}
