package dev.credroster.web;

import jakarta.inject.Singleton;

import java.io.IOException;
import java.io.InputStream;
import java.util.Properties;

/**
 * The version this build of Credroster shows: the release tag for release images (the build passes
 * {@code -PcredrosterVersion}), {@code main-<commit>} for images built from main, and {@code dev} otherwise.
 */
@Singleton
public class CredrosterVersion {

    private final String version;

    public CredrosterVersion() {
        this.version = read();
    }

    public String get() {
        return version;
    }

    private static String read() {
        try (InputStream in = CredrosterVersion.class.getResourceAsStream("/credroster-version.properties")) {
            if (in == null) {
                return "dev";
            }
            Properties properties = new Properties();
            properties.load(in);
            String value = properties.getProperty("version", "").trim();
            return value.isEmpty() ? "dev" : value;
        } catch (IOException e) {
            return "dev";
        }
    }
}
