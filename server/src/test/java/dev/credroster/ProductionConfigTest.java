package dev.credroster;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.micronaut.context.ApplicationContext;
import io.micronaut.context.env.Environment;
import io.micronaut.context.exceptions.ConfigurationException;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * What application.yml ships for production: no anonymous control panel, and no default database login. Both are only
 * in application-dev.yml, so a later change (the control panel moving to an implementation dependency, a deployment
 * forgetting its database password) cannot turn into an exposure without anyone noticing.
 */
class ProductionConfigTest {

    /** The configuration a deployment with no MICRONAUT_ENVIRONMENTS reads, loaded without starting any beans. */
    private static Environment production(Map<String, Object> extra) {
        ApplicationContext context = ApplicationContext.builder().deduceEnvironment(false).properties(extra).build();
        return context.getEnvironment().start();
    }

    @Test
    void theControlPanelIsNotConfiguredForProduction() {
        Environment env = production(Map.of());
        // Loaded: application.yml is read (a property it sets is there).
        assertEquals("session", env.getProperty("micronaut.security.authentication", String.class).orElseThrow());
        assertFalse(env.containsProperty("micronaut.control-panel.enabled"));
        assertFalse(env.containsProperty("micronaut.control-panel.security.access"));
    }

    @Test
    void theDatabaseLoginHasNoDefault() {
        Environment env = production(Map.of());
        assertThrows(ConfigurationException.class, () -> env.getProperty("datasources.default.password", String.class));
        assertThrows(ConfigurationException.class, () -> env.getProperty("datasources.default.username", String.class));
    }

    @Test
    void theDatabaseLoginComesFromTheEnvironment() {
        Environment env = production(Map.of("DATASOURCES_DEFAULT_USERNAME", "credroster", "DATASOURCES_DEFAULT_PASSWORD", "s3cret"));
        assertEquals("credroster", env.getProperty("datasources.default.username", String.class).orElseThrow());
        assertEquals("s3cret", env.getProperty("datasources.default.password", String.class).orElseThrow());
    }
}
