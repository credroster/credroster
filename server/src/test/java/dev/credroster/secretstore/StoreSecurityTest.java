package dev.credroster.secretstore;

import dev.credroster.source.OutboundUrlGuard;
import io.micronaut.http.client.HttpClient;
import io.micronaut.http.client.annotation.Client;
import io.micronaut.serde.ObjectMapper;
import io.micronaut.test.extensions.junit5.annotation.MicronautTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * What an organization's store settings may not do: sign in as Credroster's own cloud identity on a shared deployment,
 * send that identity's token anywhere but the cloud's own hosts, or change the host or path a request goes to.
 */
@MicronautTest
class StoreSecurityTest {

    @Inject @Client HttpClient http;
    @Inject ObjectMapper json;

    static final OutboundUrlGuard STRICT = new OutboundUrlGuard(false);
    static final OutboundUrlGuard LOCAL = new OutboundUrlGuard(true);

    static SecretStoreBackend.Config config(Map<String, String> settings) {
        return new SecretStoreBackend.Config(UUID.randomUUID(), settings, Map.of("clientSecret", "s"));
    }

    AzureKeyVaultBackend azure(OutboundUrlGuard guard, boolean ambient) {
        return new AzureKeyVaultBackend(http, guard, Clock.systemUTC(), new AmbientCredentials(ambient),
                "http://127.0.0.1:1/token", Map.of());
    }

    GoogleSecretManagerBackend google(OutboundUrlGuard guard, boolean ambient) {
        return new GoogleSecretManagerBackend(http, guard, json, Clock.systemUTC(), new AmbientCredentials(ambient),
                "http://127.0.0.1:1/token");
    }

    @Test
    void ambientCredentialsAreOnUnlessTheDeploymentTurnsThemOff() {
        assertTrue(new AmbientCredentials("").allowed(), "on by default");
        assertTrue(new AmbientCredentials("true").allowed());
        assertEquals(false, new AmbientCredentials("false").allowed(), "the setting turns them off");

        SecretStoreException aws = assertThrows(SecretStoreException.class, () ->
                new AwsSecretsManagerBackend(LOCAL, new AmbientCredentials(false))
                        .open(config(Map.of("region", "eu-west-1", "auth", "default"))));
        assertTrue(aws.getMessage().contains("turned off"), aws.getMessage());
        assertThrows(SecretStoreException.class, () -> azure(LOCAL, false).open(config(Map.of("vaultUrl",
                "https://v.vault.azure.net", "auth", "managed-identity"))));
        assertThrows(SecretStoreException.class, () -> azure(LOCAL, false).open(config(Map.of("vaultUrl",
                "https://v.vault.azure.net", "auth", "workload-identity"))));
        assertThrows(SecretStoreException.class, () -> google(LOCAL, false).open(config(Map.of("projectId", "p1",
                "auth", "metadata"))));
    }

    @Test
    void credentialsOfTheOrganizationsOwnWorkWhenAmbientIsOff() {
        assertDoesNotThrow(() -> new AwsSecretsManagerBackend(LOCAL, new AmbientCredentials(false)).open(
                new SecretStoreBackend.Config(UUID.randomUUID(), Map.of("region", "eu-west-1", "auth", "access-key",
                        "accessKeyId", "AKIA"), Map.of("secretAccessKey", "k"))));
        assertDoesNotThrow(() -> azure(LOCAL, false).open(config(Map.of("vaultUrl", "https://v.vault.azure.net",
                "auth", "client-secret", "tenantId", "t", "clientId", "c"))));
    }

    @Test
    void aPlatformTokenGoesOnlyToTheCloudsOwnHosts() {
        // 8.8.8.8 passes the private-address guard, so only the host allowlist stands in the way.
        SecretStoreException azure = assertThrows(SecretStoreException.class, () -> azure(STRICT, true).open(
                config(Map.of("vaultUrl", "https://8.8.8.8", "auth", "managed-identity"))));
        assertTrue(azure.getMessage().contains("Azure Key Vault address"), azure.getMessage());
        assertThrows(SecretStoreException.class, () -> azure(STRICT, true).open(config(Map.of("vaultUrl",
                "https://8.8.8.8", "auth", "workload-identity"))));

        SecretStoreException google = assertThrows(SecretStoreException.class, () -> google(STRICT, true).open(
                config(Map.of("projectId", "p1", "auth", "metadata", "endpoint", "https://8.8.8.8"))));
        assertTrue(google.getMessage().contains("Google Secret Manager address"), google.getMessage());
    }

    @Test
    void valuesTypedByAnOrganizationCannotChangeWhereARequestGoes() {
        SecretStoreException project = assertThrows(SecretStoreException.class, () -> google(LOCAL, true).open(
                config(Map.of("projectId", "x/secrets/../../other", "auth", "metadata"))));
        assertTrue(project.getMessage().contains("project id"), project.getMessage());

        SecretStore tenant = azure(LOCAL, true).open(config(Map.of("vaultUrl", "https://v.vault.azure.net",
                "auth", "client-secret", "tenantId", "t/../x", "clientId", "c")));
        assertTrue(assertThrows(SecretStoreException.class, () -> tenant.put("a", SecretValue.of("v")))
                .getMessage().contains("tenant id"));
        SecretStore managed = azure(LOCAL, true).open(config(Map.of("vaultUrl", "https://v.vault.azure.net",
                "auth", "managed-identity", "managedClientId", "x&resource=https://other")));
        assertTrue(assertThrows(SecretStoreException.class, () -> managed.put("a", SecretValue.of("v")))
                .getMessage().contains("client id"));
    }

    @Test
    void pathsAndIdentifiersAreChecked() {
        assertEquals("team/secrets", StoreInputs.path("team/secrets", "the mount"));
        assertEquals("", StoreInputs.path("", "the mount"));
        for (String bad : new String[] {"a/../b", "..", "a//b", "a?x=1", "a#b", "a b", "a%2e%2e/b"}) {
            assertThrows(SecretStoreException.class, () -> StoreInputs.path(bad, "the mount"), bad);
        }
        assertEquals("my-project:eu", StoreInputs.identifier("my-project:eu", "the project id"));
        for (String bad : new String[] {"a/b", "a b", "a&b=c", "-x", "a?b"}) {
            assertThrows(SecretStoreException.class, () -> StoreInputs.identifier(bad, "the id"), bad);
        }
    }

    @Test
    void secretsAreKeyedByAHashThatDoesNotCollideLikeHashCode() {
        // "Aa" and "BB" have the same String.hashCode(); a cache keyed on it would hand one the other's token.
        assertEquals("Aa".hashCode(), "BB".hashCode());
        assertNotEquals(StoreInputs.fingerprint("Aa"), StoreInputs.fingerprint("BB"));
        assertEquals(64, StoreInputs.fingerprint("x").length());
    }
}
