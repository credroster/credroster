package dev.credroster.secretstore;

import io.micronaut.context.annotation.Requires;
import io.micronaut.context.env.Environment;
import io.micronaut.context.event.ApplicationEventListener;
import io.micronaut.runtime.server.event.ServerStartupEvent;
import jakarta.inject.Singleton;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Verifies Credroster's own secret store can hold values at startup (write, read back, delete), so a misconfigured or
 * unreachable store fails the boot with an actionable message instead of surfacing later at the first fingerprint or
 * secret store save. Runs in development too (dev configures the platform store from the environment the same way a deployment
 * does), so a bad store fails the boot there as well. Off only under the {@code test} environment (tests use the
 * in-memory store) and when {@code CREDROSTER_SECRET_STORE_PLATFORM_VERIFY_ON_START=false}.
 */
@Singleton
@Requires(notEnv = Environment.TEST)
public class PlatformSecretsStartupProbe implements ApplicationEventListener<ServerStartupEvent> {

    private static final Logger LOG = LoggerFactory.getLogger(PlatformSecretsStartupProbe.class);

    private final PlatformSecrets platform;
    private final EnvSource env;

    public PlatformSecretsStartupProbe(PlatformSecrets platform, EnvSource env) {
        this.platform = platform;
        this.env = env;
    }

    @Override
    public void onApplicationEvent(ServerStartupEvent event) {
        String verify = env.get(PlatformStoreFactory.ENV_VERIFY_ON_START);
        if (verify != null && "false".equalsIgnoreCase(verify.trim())) {
            LOG.info("platform secret store verification skipped ({}=false)", PlatformStoreFactory.ENV_VERIFY_ON_START);
            return;
        }
        platform.probe();
        LOG.info("platform secret store verified");
    }
}
