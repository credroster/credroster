package dev.credroster.source;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Where a source sends a credential's value: its base URL, every {@code ...Url} setting (an API key source's probe and
 * revoke addresses), and the headers that carry the value. A credential is pinned to this when its value is added, so
 * an admin who points a source somewhere else cannot make Credroster send people's values there (finding 2026-12-03/02).
 * Settings that do not change where a value goes, such as the display name or {@code deadStatuses}, are left out.
 */
public final class SourceDestination {

    private SourceDestination() {
    }

    /** Whether a setting decides where, or how, a credential's value is sent. */
    static boolean relevant(String key) {
        return key.endsWith("Url") || key.equals("authHeader") || key.equals("authScheme") || key.startsWith("header.");
    }

    /** A SHA-256 over the settings that decide where a value goes, in a stable order. */
    public static String fingerprint(SourceSettings settings) {
        Map<String, String> sorted = new TreeMap<>();
        sorted.put("baseUrl", blankToEmpty(settings.baseUrl()));
        settings.values().forEach((k, v) -> {
            if (k != null && relevant(k) && v != null && !v.isBlank()) {
                sorted.put(k, v.trim());
            }
        });
        StringBuilder canonical = new StringBuilder();
        sorted.forEach((k, v) -> canonical.append(k).append('=').append(v).append('\n'));
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(canonical.toString().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * The hosts a value goes to, for people deciding whether to confirm a change: the base URL's and each address
     * setting's host. Empty when the source uses its built-in address.
     */
    public static Set<String> hosts(SourceSettings settings) {
        Set<String> hosts = new LinkedHashSet<>();
        addHost(hosts, settings.baseUrl());
        new TreeMap<>(settings.values()).forEach((k, v) -> {
            if (k != null && k.endsWith("Url")) {
                addHost(hosts, v);
            }
        });
        return hosts;
    }

    private static void addHost(Set<String> hosts, String url) {
        if (url == null || url.isBlank()) {
            return;
        }
        try {
            URI uri = URI.create(url.trim());
            if (uri.getHost() != null) {
                hosts.add(uri.getPort() > 0 ? uri.getHost() + ":" + uri.getPort() : uri.getHost());
            }
        } catch (IllegalArgumentException ignored) {
            // An address that does not parse is refused when it is saved; nothing to show.
        }
    }

    private static String blankToEmpty(String value) {
        return value == null ? "" : value.trim();
    }
}
