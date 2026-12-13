package dev.credroster.secretstore;

import dev.credroster.source.OutboundUrlGuard;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.secretsmanager.SecretsManagerClient;
import software.amazon.awssdk.services.secretsmanager.model.ResourceNotFoundException;

import java.net.URI;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The AWS Secrets Manager backend against Moto, an AWS emulator, in Testcontainers. */
class AwsSecretsManagerBackendTest {

    static GenericContainer<?> moto = new GenericContainer<>("motoserver/moto:5.1.4").withExposedPorts(5000)
            .waitingFor(Wait.forHttp("/moto-api/").forStatusCode(200));
    static AwsSecretsManagerBackend backend = new AwsSecretsManagerBackend(new OutboundUrlGuard(true), new AmbientCredentials(true));

    @BeforeAll
    static void start() {
        moto.start();
    }

    @AfterAll
    static void stop() {
        backend.close();
        moto.stop();
    }

    static String endpoint() {
        return "http://" + moto.getHost() + ":" + moto.getMappedPort(5000);
    }

    static SecretStoreBackend.Config config(Map<String, String> extra) {
        Map<String, String> settings = new java.util.HashMap<>(Map.of("region", "eu-west-1", "auth", "access-key",
                "accessKeyId", "AKIATEST", "endpoint", endpoint(), "prefix", "credroster/"));
        settings.putAll(extra);
        return new SecretStoreBackend.Config(UUID.randomUUID(), settings, Map.of("secretAccessKey", "test"));
    }

    static SecretsManagerClient direct() {
        return SecretsManagerClient.builder().region(Region.EU_WEST_1).endpointOverride(URI.create(endpoint()))
                .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create("AKIATEST", "test")))
                .build();
    }

    @Test
    void writesReadsAndDeletesOneSecretPerValueUnderThePrefix() {
        SecretStore store = backend.open(config(Map.of()));
        String path = "credentials/" + UUID.randomUUID();
        store.put(path, SecretValue.of("kept-in-aws"));
        assertEquals("kept-in-aws", store.get(path).orElseThrow().reveal());

        try (SecretsManagerClient aws = direct()) {
            var described = aws.describeSecret(r -> r.secretId("credroster/" + path));
            assertTrue(described.tags().stream().anyMatch(t -> t.key().equals("managed-by")
                    && t.value().equals("credroster")));

            // Writing again replaces the value.
            store.put(path, SecretValue.of("rotated"));
            assertEquals("rotated", store.get(path).orElseThrow().reveal());

            store.delete(path);
            assertTrue(store.get(path).isEmpty());
            assertThrows(ResourceNotFoundException.class, () -> aws.describeSecret(r -> r.secretId("credroster/" + path)),
                    "deleted at once, not scheduled for deletion");
        }
        store.delete(path);
    }

    @Test
    void theSecretNameDoesNotDependOnTheOrganizationId() {
        // The platform store opens backends with a fixed non-org sentinel, so naming must ignore the org id. config()
        // uses a fresh random org id each call; a value written under one must be visible under another.
        String path = "credentials/" + UUID.randomUUID();
        SecretStore a = backend.open(config(Map.of()));
        a.put(path, SecretValue.of("shared"));
        try {
            SecretStore b = backend.open(config(Map.of()));
            assertEquals("shared", b.get(path).orElseThrow().reveal(),
                    "a value written under one org id is visible under another: naming is org-independent");
        } finally {
            a.delete(path);
        }
    }

    @Test
    void aCustomerKmsKeyIsUsed() {
        String path = "credentials/" + UUID.randomUUID();
        SecretStore store = backend.open(config(Map.of("kmsKeyId", "alias/credroster")));
        store.put(path, SecretValue.of("with-kms"));
        try (SecretsManagerClient aws = direct()) {
            assertEquals("alias/credroster", aws.describeSecret(r -> r.secretId("credroster/" + path)).kmsKeyId());
        }
        store.delete(path);
    }

    @Test
    void failuresSayWhichOperationFailedAndWhy() {
        SecretStoreException noRegion = assertThrows(SecretStoreException.class,
                () -> backend.open(config(Map.of("region", ""))));
        assertTrue(noRegion.getMessage().contains("region"));

        SecretStore unreachable = backend.open(config(Map.of("endpoint", "http://127.0.0.1:1")));
        SecretStoreException e = assertThrows(SecretStoreException.class,
                () -> unreachable.put("credentials/x", SecretValue.of("v")));
        assertTrue(e.getMessage().startsWith("AWS Secrets Manager write failed: "), e.getMessage());
    }

    @Test
    void describesItsSettingsWithAccessKeyFieldsOnlyForAccessKeys() {
        var fields = backend.fields();
        assertTrue(fields.stream().anyMatch(f -> f.name().equals("secretAccessKey") && f.secret()
                && "auth=access-key".equals(f.onlyWhen())));
        assertTrue(fields.stream().anyMatch(f -> f.name().equals("auth") && f.options().contains("default")));
    }
}
