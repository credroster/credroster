package dev.credroster;

import static org.junit.jupiter.api.Assertions.assertFalse;

import io.micronaut.context.ApplicationContext;
import org.junit.jupiter.api.Test;

/**
 * A deployment that sets no MICRONAUT_ENVIRONMENTS must not get the dev profile (anonymous management endpoints,
 * private hosts, the control panel). The Micronaut scaffold's {@code defaultEnvironments("dev")} did exactly that.
 */
class DefaultEnvironmentTest {

    @Test
    void noEnvironmentMeansNoDevProfile() {
        try (ApplicationContext context = ApplicationContext.builder().deduceEnvironment(false).build()) {
            assertFalse(context.getEnvironment().getActiveNames().contains("dev"),
                    "active environments: " + context.getEnvironment().getActiveNames());
        }
    }
}
