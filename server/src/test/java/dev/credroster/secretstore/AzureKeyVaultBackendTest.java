package dev.credroster.secretstore;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import dev.credroster.source.OutboundUrlGuard;
import io.micronaut.http.client.HttpClient;
import io.micronaut.http.client.annotation.Client;
import io.micronaut.test.extensions.junit5.annotation.MicronautTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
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
 * The Azure Key Vault backend against a stand-in for Microsoft Entra ID and Key Vault that follows their documented
 * REST APIs (there is no official Key Vault emulator). Not a substitute for a check against a real vault.
 */
@MicronautTest(transactional = false)
class AzureKeyVaultBackendTest {

    @Inject @Client HttpClient http;

    HttpServer server;
    final Map<String, String> secrets = new ConcurrentHashMap<>();
    final List<String> requests = new ArrayList<>();
    final List<String> tokenForms = new ArrayList<>();
    volatile int purgeConflicts;

    @BeforeEach
    void start() throws IOException {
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

    private void handle(HttpExchange ex) throws IOException {
        String method = ex.getRequestMethod();
        String path = ex.getRequestURI().getPath();
        String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        synchronized (requests) {
            requests.add(method + " " + ex.getRequestURI());
        }
        if (path.endsWith("/oauth2/v2.0/token")) {
            tokenForms.add(body);
            if (body.contains("client_secret=wrong")) {
                reply(ex, 401, "{\"error\":\"invalid_client\",\"error_description\":\"AADSTS7000215: Invalid client "
                        + "secret provided.\\r\\nTrace ID: x\"}");
            } else {
                reply(ex, 200, "{\"access_token\":\"entra-token\",\"expires_in\":3600,\"token_type\":\"Bearer\"}");
            }
            return;
        }
        if (path.equals("/metadata/identity/oauth2/token")) {
            boolean ok = "true".equals(ex.getRequestHeaders().getFirst("Metadata"));
            reply(ex, ok ? 200 : 400, ok ? "{\"access_token\":\"msi-token\",\"expires_in\":\"3600\"}" : "{}");
            return;
        }
        String auth = ex.getRequestHeaders().getFirst("Authorization");
        if (auth == null || !(auth.equals("Bearer entra-token") || auth.equals("Bearer msi-token"))) {
            reply(ex, 401, "{\"error\":{\"code\":\"Unauthorized\",\"message\":\"AKV10000: Request is missing a Bearer "
                    + "or PoP token.\"}}");
            return;
        }
        if (!"api-version=7.4".equals(ex.getRequestURI().getQuery())) {
            reply(ex, 400, "{\"error\":{\"code\":\"BadParameter\",\"message\":\"api-version is required\"}}");
            return;
        }
        Matcher m = Pattern.compile("^/(secrets|deletedsecrets)/([0-9A-Za-z-]+)$").matcher(path);
        if (!m.matches()) {
            reply(ex, 400, "{\"error\":{\"code\":\"BadParameter\",\"message\":\"bad secret name\"}}");
            return;
        }
        String name = m.group(2);
        if (m.group(1).equals("deletedsecrets")) {
            if (purgeConflicts > 0) {
                purgeConflicts--;
                reply(ex, 409, "{\"error\":{\"code\":\"Conflict\",\"message\":\"Secret is currently being deleted.\"}}");
            } else {
                reply(ex, 204, null);
            }
            return;
        }
        switch (method) {
            case "PUT" -> {
                Matcher v = Pattern.compile("\"value\":\"([^\"]*)\"").matcher(body);
                secrets.put(name, v.find() ? v.group(1) : "");
                reply(ex, 200, "{\"id\":\"" + url() + "/secrets/" + name + "/1\"}");
            }
            case "GET" -> {
                String value = secrets.get(name);
                if (value == null) {
                    reply(ex, 404, "{\"error\":{\"code\":\"SecretNotFound\",\"message\":\"A secret with (name/id) "
                            + name + " was not found in this key vault.\"}}");
                } else {
                    reply(ex, 200, "{\"value\":\"" + value + "\"}");
                }
            }
            case "DELETE" -> {
                if (secrets.remove(name) == null) {
                    reply(ex, 404, "{\"error\":{\"code\":\"SecretNotFound\",\"message\":\"not found\"}}");
                } else {
                    reply(ex, 200, "{\"recoveryId\":\"" + url() + "/deletedsecrets/" + name + "\"}");
                }
            }
            default -> reply(ex, 405, "{}");
        }
    }

    private static void reply(HttpExchange ex, int status, String body) throws IOException {
        if (body == null) {
            ex.sendResponseHeaders(status, -1);
        } else {
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(status, bytes.length);
            ex.getResponseBody().write(bytes);
        }
        ex.close();
    }

    AzureKeyVaultBackend backend(Map<String, String> env) {
        return new AzureKeyVaultBackend(http, new OutboundUrlGuard(true), Clock.systemUTC(),
                new AmbientCredentials(true), url() + "/metadata/identity/oauth2/token", env);
    }

    SecretStoreBackend.Config clientSecret(String secret, Map<String, String> extra) {
        Map<String, String> settings = new HashMap<>(Map.of("vaultUrl", url(), "auth", "client-secret",
                "tenantId", "tenant-1", "clientId", "app-1", "authorityHost", url(), "prefix", "credroster-"));
        settings.putAll(extra);
        return new SecretStoreBackend.Config(UUID.randomUUID(), settings, Map.of("clientSecret", secret));
    }

    @Test
    void writesReadsDeletesAndPurgesWithAServicePrincipal() {
        SecretStore store = backend(Map.of()).open(clientSecret("s3cret", Map.of()));
        String id = UUID.randomUUID().toString();
        store.put("credentials/" + id, SecretValue.of("kept-in-azure"));
        assertEquals("kept-in-azure", secrets.get("credroster-credentials-" + id), "slashes become dashes");
        assertEquals("kept-in-azure", store.get("credentials/" + id).orElseThrow().reveal());

        purgeConflicts = 2; // Key Vault is still deleting: the purge is retried.
        store.delete("credentials/" + id);
        assertTrue(store.get("credentials/" + id).isEmpty());
        assertEquals(3, requests.stream().filter(r -> r.startsWith("DELETE /deletedsecrets/")).count());

        assertEquals(1, tokenForms.size(), "the Entra ID token is reused");
        assertTrue(tokenForms.get(0).contains("grant_type=client_credentials"));
        assertTrue(tokenForms.get(0).contains("scope=https%3A%2F%2Fvault.azure.net%2F.default"));
        assertTrue(requests.contains("POST /tenant-1/oauth2/v2.0/token"));
    }

    @Test
    void withoutPurgeDeletedValuesStaySoftDeleted() {
        SecretStore store = backend(Map.of()).open(clientSecret("s3cret", Map.of("purge", "no")));
        store.put("credentials/a", SecretValue.of("v"));
        store.delete("credentials/a");
        assertTrue(requests.stream().noneMatch(r -> r.startsWith("DELETE /deletedsecrets/")));
    }

    @Test
    void signInFailuresAndKeyVaultErrorsSayWhy() {
        SecretStoreException signIn = assertThrows(SecretStoreException.class, () ->
                backend(Map.of()).open(clientSecret("wrong", Map.of())).put("credentials/a", SecretValue.of("v")));
        assertEquals("signing in to Microsoft Entra ID failed: AADSTS7000215: Invalid client secret provided.",
                signIn.getMessage());

        SecretStore store = backend(Map.of()).open(clientSecret("s3cret", Map.of()));
        SecretStoreException tooLong = assertThrows(SecretStoreException.class,
                () -> store.put("credentials/" + "x".repeat(130), SecretValue.of("v")));
        assertTrue(tooLong.getMessage().contains("longer than Key Vault allows"));
    }

    @Test
    void workloadIdentityExchangesTheFederatedToken() throws IOException {
        Path file = Files.createTempFile("azure-token", ".jwt");
        Files.writeString(file, "federated.jwt.value");
        try {
            SecretStore store = backend(Map.of("AZURE_FEDERATED_TOKEN_FILE", file.toString(), "AZURE_TENANT_ID",
                    "tenant-2", "AZURE_CLIENT_ID", "wi-client")).open(new SecretStoreBackend.Config(UUID.randomUUID(),
                    Map.of("vaultUrl", url(), "auth", "workload-identity", "authorityHost", url()), Map.of()));
            store.put("credentials/b", SecretValue.of("v"));
            String form = tokenForms.get(0);
            assertTrue(form.contains("client_assertion=federated.jwt.value"));
            assertTrue(form.contains("client_assertion_type=urn%3Aietf%3Aparams%3Aoauth%3Aclient-assertion-type%3Ajwt-bearer"));
            assertTrue(requests.contains("POST /tenant-2/oauth2/v2.0/token"));
        } finally {
            Files.deleteIfExists(file);
        }
        SecretStoreException missing = assertThrows(SecretStoreException.class, () -> backend(Map.of())
                .open(new SecretStoreBackend.Config(UUID.randomUUID(), Map.of("vaultUrl", url(), "auth",
                        "workload-identity"), Map.of())).put("credentials/c", SecretValue.of("v")));
        assertTrue(missing.getMessage().contains("AZURE_FEDERATED_TOKEN_FILE"));
    }

    @Test
    void managedIdentityUsesTheMetadataService() {
        SecretStore store = backend(Map.of()).open(new SecretStoreBackend.Config(UUID.randomUUID(), Map.of(
                "vaultUrl", url(), "auth", "managed-identity", "managedClientId", "user-assigned-1"), Map.of()));
        store.put("credentials/d", SecretValue.of("via-msi"));
        assertEquals("via-msi", store.get("credentials/d").orElseThrow().reveal());
        assertTrue(requests.stream().anyMatch(r -> r.startsWith("GET /metadata/identity/oauth2/token?")
                && r.contains("resource=https://vault.azure.net") && r.contains("client_id=user-assigned-1")));
    }
}
