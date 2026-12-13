package dev.credroster.secretstore;

import com.sun.net.httpserver.HttpServer;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.client.BlockingHttpClient;
import io.micronaut.http.client.HttpClient;
import io.micronaut.http.client.annotation.Client;
import io.micronaut.test.extensions.junit5.annotation.MicronautTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The Vault and OpenBao backends against real servers (dev mode in Testcontainers). */
@MicronautTest(transactional = false)
class KvBackendContainerTest {

    static GenericContainer<?> openbao = devServer("openbao/openbao:latest", "bao");
    static GenericContainer<?> vault = devServer("hashicorp/vault:1.18", "vault");

    @Inject VaultBackend vaultBackend;
    @Inject OpenBaoBackend openBaoBackend;
    @Inject @Client HttpClient http;

    static GenericContainer<?> devServer(String image, String binary) {
        return new GenericContainer<>(image)
                .withCommand("server", "-dev", "-dev-root-token-id=root", "-dev-listen-address=0.0.0.0:8200")
                .withEnv("SKIP_SETCAP", "true")
                .withExposedPorts(8200)
                .waitingFor(Wait.forHttp("/v1/sys/health").forStatusCode(200));
    }

    @BeforeAll
    static void start() {
        openbao.start();
        vault.start();
    }

    @AfterAll
    static void stop() {
        openbao.stop();
        vault.stop();
    }

    static String address(GenericContainer<?> c) {
        return "http://" + c.getHost() + ":" + c.getMappedPort(8200);
    }

    SecretStoreBackend.Config tokenConfig(GenericContainer<?> c, String token) {
        return new SecretStoreBackend.Config(UUID.randomUUID(), Map.of("address", address(c), "mount", "secret",
                "prefix", "credroster", "auth", "token"), Map.of("token", token));
    }

    void roundTrip(SecretStore store) {
        String path = "credentials/" + UUID.randomUUID();
        store.put(path, SecretValue.of("kept"));
        assertEquals("kept", store.get(path).orElseThrow().reveal());
        store.delete(path);
        assertTrue(store.get(path).isEmpty());
    }

    @Test
    @SuppressWarnings("unchecked")
    void tokenSignInWritesUnderThePrefixInVaultAndOpenBao() {
        for (var entry : Map.of(vaultBackend, vault, openBaoBackend, openbao).entrySet()) {
            SecretStore store = entry.getKey().open(tokenConfig(entry.getValue(), "root"));
            roundTrip(store);
            store.put("credentials/where", SecretValue.of("here"));
            Map<String, Object> raw = http.toBlocking().retrieve(HttpRequest.GET(address(entry.getValue())
                    + "/v1/secret/data/credroster/credentials/where").header("X-Vault-Token", "root"), Map.class);
            assertEquals("here", ((Map<?, ?>) ((Map<?, ?>) raw.get("data")).get("data")).get("value"),
                    entry.getKey().displayName());
        }
    }

    @Test
    void aWrongTokenIsReportedClearly() {
        SecretStore store = openBaoBackend.open(tokenConfig(openbao, "wrong"));
        SecretStoreException e = assertThrows(SecretStoreException.class,
                () -> store.put("credentials/x", SecretValue.of("v")));
        assertTrue(e.getMessage().contains("OpenBao write failed with status 403"), e.getMessage());
    }

    @Test
    @SuppressWarnings("unchecked")
    void appRoleSignInWithAPolicyLimitedToThePrefix() {
        for (var entry : Map.of(vaultBackend, vault, openBaoBackend, openbao).entrySet()) {
            BlockingHttpClient admin = http.toBlocking();
            String base = address(entry.getValue());
            admin.exchange(HttpRequest.POST(base + "/v1/sys/auth/approle", Map.of("type", "approle"))
                    .header("X-Vault-Token", "root"));
            admin.exchange(HttpRequest.PUT(base + "/v1/sys/policies/acl/credroster", Map.of("policy",
                    "path \"secret/data/credroster/*\" { capabilities = [\"create\", \"read\", \"update\", \"delete\"] }\n"
                            + "path \"secret/metadata/credroster/*\" { capabilities = [\"read\", \"delete\"] }"))
                    .header("X-Vault-Token", "root"));
            admin.exchange(HttpRequest.POST(base + "/v1/auth/approle/role/credroster", Map.of(
                    "token_policies", List.of("credroster"), "token_ttl", "1h")).header("X-Vault-Token", "root"));
            Map<String, Object> roleId = admin.retrieve(HttpRequest.GET(base
                    + "/v1/auth/approle/role/credroster/role-id").header("X-Vault-Token", "root"), Map.class);
            Map<String, Object> secretId = admin.retrieve(HttpRequest.POST(base
                    + "/v1/auth/approle/role/credroster/secret-id", Map.of()).header("X-Vault-Token", "root"),
                    Map.class);

            SecretStore store = entry.getKey().open(new SecretStoreBackend.Config(UUID.randomUUID(), Map.of(
                    "address", base, "mount", "secret", "prefix", "credroster", "auth", "approle",
                    "roleId", (String) ((Map<?, ?>) roleId.get("data")).get("role_id"), "approleMount", "approle"),
                    Map.of("secretId", (String) ((Map<?, ?>) secretId.get("data")).get("secret_id"))));
            roundTrip(store);

            // Outside the prefix the policy refuses, so the backend cannot touch the rest of the mount.
            SecretStore outside = entry.getKey().open(new SecretStoreBackend.Config(UUID.randomUUID(), Map.of(
                    "address", base, "mount", "secret", "prefix", "elsewhere", "auth", "approle",
                    "roleId", (String) ((Map<?, ?>) roleId.get("data")).get("role_id"), "approleMount", "approle"),
                    Map.of("secretId", (String) ((Map<?, ?>) secretId.get("data")).get("secret_id"))));
            assertThrows(SecretStoreException.class, () -> outside.put("credentials/x", SecretValue.of("v")),
                    entry.getKey().displayName());
        }
    }

    @Test
    void vaultSendsTheNamespaceOpenBaoDoesNotAskForOne() throws Exception {
        AtomicReference<String> namespace = new AtomicReference<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            namespace.set(exchange.getRequestHeaders().getFirst("X-Vault-Namespace"));
            byte[] body = "{\"data\":{\"data\":{\"value\":\"v\"}}}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        try {
            SecretStore store = vaultBackend.open(new SecretStoreBackend.Config(UUID.randomUUID(), Map.of(
                    "address", "http://127.0.0.1:" + server.getAddress().getPort(), "namespace", "admin/team",
                    "auth", "token"), Map.of("token", "t")));
            store.get("credentials/x");
            assertEquals("admin/team", namespace.get());
            assertTrue(vaultBackend.fields().stream().anyMatch(f -> f.name().equals("namespace")));
            assertTrue(openBaoBackend.fields().stream().noneMatch(f -> f.name().equals("namespace")));
        } finally {
            server.stop(0);
        }
    }

}
