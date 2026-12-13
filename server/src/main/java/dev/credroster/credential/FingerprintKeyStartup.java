package dev.credroster.credential;

import dev.credroster.secretstore.EnvSource;
import dev.credroster.secretstore.PlatformStoreFactory;
import io.micronaut.context.event.ApplicationEventListener;
import io.micronaut.core.annotation.Order;
import io.micronaut.runtime.server.event.ServerStartupEvent;
import jakarta.inject.Singleton;

/**
 * Loads the value fingerprint key at startup, creating it if the platform store has none, so every instance has the
 * same key before it fingerprints a value, and an instance whose store cannot give it one fails to start rather than
 * failing at the first credential. Runs after {@link dev.credroster.secretstore.PlatformSecretsStartupProbe}, which
 * says more clearly when the store itself is the problem. Skipped, like that check, when
 * {@code CREDROSTER_SECRET_STORE_PLATFORM_VERIFY_ON_START=false}; the key is then created at first use, under the same
 * lock.
 */
@Singleton
@Order(100)
public class FingerprintKeyStartup implements ApplicationEventListener<ServerStartupEvent> {

    private final FingerprintService fingerprints;
    private final EnvSource env;

    public FingerprintKeyStartup(FingerprintService fingerprints, EnvSource env) {
        this.fingerprints = fingerprints;
        this.env = env;
    }

    @Override
    public void onApplicationEvent(ServerStartupEvent event) {
        String verify = env.get(PlatformStoreFactory.ENV_VERIFY_ON_START);
        if (verify != null && "false".equalsIgnoreCase(verify.trim())) {
            return;
        }
        fingerprints.loadKey();
    }
}
