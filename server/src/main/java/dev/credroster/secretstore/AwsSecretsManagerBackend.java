package dev.credroster.secretstore;

import dev.credroster.source.OutboundUrlGuard;
import jakarta.annotation.PreDestroy;
import jakarta.inject.Singleton;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.secretsmanager.SecretsManagerClient;
import software.amazon.awssdk.services.secretsmanager.SecretsManagerClientBuilder;
import software.amazon.awssdk.services.secretsmanager.model.CreateSecretRequest;
import software.amazon.awssdk.services.secretsmanager.model.InvalidRequestException;
import software.amazon.awssdk.services.secretsmanager.model.ResourceExistsException;
import software.amazon.awssdk.services.secretsmanager.model.ResourceNotFoundException;
import software.amazon.awssdk.services.secretsmanager.model.Tag;
import software.amazon.awssdk.services.sts.StsClient;
import software.amazon.awssdk.services.sts.auth.StsAssumeRoleCredentialsProvider;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * AWS Secrets Manager. One secret per value, named {@code <prefix><path>}, tagged {@code managed-by=credroster}.
 * Credentials: the default AWS chain (IAM role, EKS service account, instance profile, environment) or an access key,
 * optionally assuming a role on top (for another account). Deleting is immediate
 * ({@code ForceDeleteWithoutRecovery}): a revoked value must be gone, not scheduled for deletion.
 */
@Singleton
public class AwsSecretsManagerBackend implements SecretStoreBackend {

    /** A client unused for this long is closed, so rotated or removed settings do not keep connections open. */
    private static final Duration IDLE = Duration.ofMinutes(15);

    private final OutboundUrlGuard guard;
    private final AmbientCredentials ambient;
    private final Map<String, Cached> clients = new ConcurrentHashMap<>();

    private static final class Cached {
        final SecretsManagerClient client;
        volatile Instant lastUsed = Instant.now();

        Cached(SecretsManagerClient client) {
            this.client = client;
        }
    }

    public AwsSecretsManagerBackend(OutboundUrlGuard guard, AmbientCredentials ambient) {
        this.guard = guard;
        this.ambient = ambient;
    }

    @Override
    public String type() {
        return "aws";
    }

    @Override
    public String displayName() {
        return "AWS Secrets Manager";
    }

    @Override
    public List<Field> fields() {
        return List.of(
                Field.text("region", "Region", true, null, "eu-west-1"),
                new Field("prefix", "Name prefix", true, false, "Secret names start with this.", "credroster/",
                        List.of(), "credroster/", null),
                Field.text("kmsKeyId", "KMS key", false,
                        "Optional: a customer managed key (id, ARN or alias) to encrypt values with.", null),
                Field.choice("auth", "Credentials", List.of("default", "access-key"), "default",
                        "default: the AWS credential chain where Credroster runs (IAM role, EKS service account, "
                                + "instance profile). access-key: an IAM user's key."),
                Field.text("accessKeyId", "Access key id", true, null, "AKIA...").when("auth", "access-key"),
                Field.secret("secretAccessKey", "Secret access key", true, null).when("auth", "access-key"),
                Field.text("roleArn", "Role to assume", false,
                        "Optional: an IAM role ARN to assume with these credentials, e.g. in another account.", null),
                Field.text("endpoint", "Endpoint", false,
                        "Optional: a VPC endpoint or compatible service. Leave empty for AWS.", null));
    }

    @Override
    public SecretStore open(Config config) {
        String region = config.setting("region", "");
        if (region.isBlank()) {
            throw new SecretStoreException("a region is required");
        }
        String endpoint = config.setting("endpoint", "");
        if (!endpoint.isBlank()) {
            try {
                guard.check(endpoint);
            } catch (IllegalArgumentException e) {
                throw new SecretStoreException("the endpoint is not allowed: " + e.getMessage());
            }
        }
        if (!region.matches("[a-z0-9-]{1,32}")) {
            throw new SecretStoreException("the region may only contain lowercase letters, digits and dashes");
        }
        boolean accessKey = config.setting("auth", "default").equals("access-key");
        if (!accessKey) {
            // The default chain is Credroster's own AWS identity (and so is any role assumed with it).
            ambient.require("Signing in with Credroster's own AWS credentials");
        }
        String key = String.join("|", region, endpoint, config.setting("auth", "default"),
                config.setting("accessKeyId", ""), StoreInputs.fingerprint(String.valueOf(
                        config.secret("secretAccessKey"))), config.setting("roleArn", ""));
        evictIdle();
        Cached cached = clients.computeIfAbsent(key, k -> new Cached(build(region, endpoint, accessKey, config)));
        cached.lastUsed = Instant.now();
        return new AwsStore(cached.client, config.setting("prefix", "credroster/"), config.setting("kmsKeyId", ""));
    }

    private void evictIdle() {
        Instant cutoff = Instant.now().minus(IDLE);
        clients.entrySet().removeIf(e -> {
            if (e.getValue().lastUsed.isBefore(cutoff)) {
                e.getValue().client.close();
                return true;
            }
            return false;
        });
    }

    private static SecretsManagerClient build(String region, String endpoint, boolean accessKey, Config config) {
        AwsCredentialsProvider credentials;
        if (accessKey) {
            String id = config.setting("accessKeyId", "");
            String secret = config.secret("secretAccessKey");
            if (id.isBlank() || secret == null) {
                throw new SecretStoreException("an access key id and secret access key are required");
            }
            credentials = StaticCredentialsProvider.create(AwsBasicCredentials.create(id, secret));
        } else {
            credentials = DefaultCredentialsProvider.builder().build();
        }
        String roleArn = config.setting("roleArn", "");
        if (!roleArn.isBlank()) {
            var sts = StsClient.builder().region(Region.of(region)).credentialsProvider(credentials);
            if (!endpoint.isBlank()) {
                sts.endpointOverride(URI.create(endpoint));
            }
            credentials = StsAssumeRoleCredentialsProvider.builder().stsClient(sts.build())
                    .refreshRequest(r -> r.roleArn(roleArn).roleSessionName("credroster")).build();
        }
        SecretsManagerClientBuilder builder = SecretsManagerClient.builder().region(Region.of(region))
                .credentialsProvider(credentials);
        if (!endpoint.isBlank()) {
            builder.endpointOverride(URI.create(endpoint));
        }
        return builder.build();
    }

    @PreDestroy
    void close() {
        clients.values().forEach(c -> c.client.close());
    }

    /** One secret per value. */
    record AwsStore(SecretsManagerClient client, String prefix, String kmsKeyId) implements SecretStore {

        @Override
        public String type() {
            return "aws";
        }

        private String name(String path) {
            return prefix + path;
        }

        @Override
        public void put(String path, SecretValue value) {
            try {
                CreateSecretRequest.Builder create = CreateSecretRequest.builder().name(name(path))
                        .secretString(value.reveal()).tags(Tag.builder().key("managed-by").value("credroster").build());
                if (!kmsKeyId.isBlank()) {
                    create.kmsKeyId(kmsKeyId);
                }
                client.createSecret(create.build());
            } catch (ResourceExistsException e) {
                try {
                    client.putSecretValue(r -> r.secretId(name(path)).secretString(value.reveal()));
                } catch (SdkException again) {
                    throw failure("write", again);
                }
            } catch (SdkException e) {
                throw failure("write", e);
            }
        }

        @Override
        public Optional<SecretValue> get(String path) {
            try {
                String value = client.getSecretValue(r -> r.secretId(name(path))).secretString();
                return Optional.ofNullable(value).map(SecretValue::of);
            } catch (ResourceNotFoundException e) {
                return Optional.empty();
            } catch (InvalidRequestException e) {
                // A secret scheduled for deletion cannot be read: for Credroster it is gone.
                return Optional.empty();
            } catch (SdkException e) {
                throw failure("read", e);
            }
        }

        @Override
        public void delete(String path) {
            try {
                client.deleteSecret(r -> r.secretId(name(path)).forceDeleteWithoutRecovery(true));
            } catch (ResourceNotFoundException e) {
                // Already gone.
            } catch (SdkException e) {
                throw failure("delete", e);
            }
        }

        private static SecretStoreException failure(String action, SdkException e) {
            String message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            int cut = message.indexOf(" (Service:");
            return new SecretStoreException("AWS Secrets Manager " + action + " failed: "
                    + (cut > 0 ? message.substring(0, cut) : message), e);
        }
    }
}
