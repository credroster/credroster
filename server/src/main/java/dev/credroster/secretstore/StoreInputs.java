package dev.credroster.secretstore;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Checks for values an organization types into a store's settings before they become part of a URL, a cache key or a
 * path. Settings are organization supplied, so none of them may change which host or path a request goes to.
 */
final class StoreInputs {

    /** A tenant (GUID or domain name), client id or project id: no separators that could change a URL's path. */
    static final Pattern IDENTIFIER = Pattern.compile("[A-Za-z0-9][A-Za-z0-9:._-]{0,127}");
    private static final Pattern SEGMENT = Pattern.compile("[A-Za-z0-9._-]{1,128}");

    private StoreInputs() {
    }

    /** {@code value} if it is a plain identifier; otherwise a message that names {@code what}. */
    static String identifier(String value, String what) {
        if (!IDENTIFIER.matcher(value).matches()) {
            throw new SecretStoreException(what + " may only contain letters, digits, dots, dashes, underscores and colons");
        }
        return value;
    }

    /** A path of plain segments such as {@code team/secrets}: no empty, {@code .} or {@code ..} segments. */
    static String path(String value, String what) {
        if (value.isEmpty()) {
            return value;
        }
        for (String segment : value.split("/", -1)) {
            if (!SEGMENT.matcher(segment).matches() || segment.equals(".") || segment.equals("..")) {
                throw new SecretStoreException(what + " may only contain letters, digits, dots, dashes, underscores "
                        + "and slashes between names");
            }
        }
        return value;
    }

    /** Whether {@code uri}'s host is one of {@code exact}, or a subdomain of one of {@code suffixes}. */
    static boolean hostIn(URI uri, List<String> exact, List<String> suffixes) {
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
        return exact.contains(host) || suffixes.stream().anyMatch(s -> host.endsWith("." + s));
    }

    /** A hash of a secret to key a cache on. Unlike {@code hashCode()}, two secrets do not collide in practice. */
    static String fingerprint(String secret) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(secret.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
