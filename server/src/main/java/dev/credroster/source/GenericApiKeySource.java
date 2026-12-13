package dev.credroster.source;

import dev.credroster.secretstore.SecretValue;
import dev.credroster.spec.CredentialSpec;
import jakarta.inject.Singleton;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * An API key for any HTTP service. The organization configures a probe URL; a 2xx answer means the key is live, a
 * "refused" status (by default 401 and 403) means it is dead, anything else is unknown. Scopes cannot be inspected, so
 * credentials are {@code UNVERIFIABLE}.
 *
 * <p>Settings: {@code probeUrl} (required), {@code authHeader} (default Authorization), {@code authScheme} (default
 * Bearer; empty or {@code none} sends the raw key; {@code Basic} sends the value, written as {@code user:secret}, as
 * HTTP Basic auth), {@code header.<Name>} for fixed extra headers (e.g. {@code header.anthropic-version}), and
 * {@code deadStatuses} (comma separated, default {@code 401,403}).
 *
 * <p>Organizations can have several of these: the built-in {@code apikey}, and any number of named ones
 * ({@code apikey:<key>}, see {@link ApiKeySources}), each with its own settings.
 */
@Singleton
public class GenericApiKeySource implements CredentialSource {

    public static final String ID = "apikey";
    static final String HEADER_PREFIX = "header.";

    private static final SourceDescriptor DESCRIPTOR = new SourceDescriptor(ID, "Generic API key",
            CredentialKind.API_KEY, Set.of(), Set.of());

    private final SourceHttp http;

    public GenericApiKeySource(SourceHttp http) {
        this.http = http;
    }

    @Override
    public SourceDescriptor descriptor() {
        return DESCRIPTOR;
    }

    @Override
    public SpecCheck checkSpec(CredentialSpec spec, SourceSettings settings) {
        List<String> problems = new ArrayList<>();
        if (settings.value("probeUrl", "").isBlank()) {
            problems.add("configure a probeUrl for the apikey source before adding specs");
        }
        return SpecCheck.problems(problems);
    }

    @Override
    public List<GuideStep> guide(CredentialSpec spec, SourceSettings settings) {
        String text = spec.instructions() == null || spec.instructions().isBlank()
                ? "Create an API key for " + spec.name() + " and paste it below." : spec.instructions();
        return List.of(new GuideStep.Instructions(text));
    }

    @Override
    public Inspection inspect(SecretValue value, SourceSettings settings) {
        String probe = settings.value("probeUrl", "");
        if (probe.isBlank()) {
            return Inspection.unknown("probeUrl is not configured");
        }
        Optional<SourceHttp.Result> result = http.get(probe, headers(value, settings));
        if (result.isEmpty()) {
            return Inspection.unknown("source could not be reached");
        }
        int status = result.get().status();
        if (status >= 200 && status < 300) {
            return Inspection.live(Optional.empty(), Optional.empty(), Optional.empty());
        }
        if (deadStatuses(settings).contains(status)) {
            return Inspection.dead("source rejected the key (" + status + ")");
        }
        return Inspection.unknown("unexpected status " + status);
    }

    /** Revocation needs a {@code revokeUrl}: a URL where the key revokes itself. */
    @Override
    public boolean canRevoke(SourceSettings settings) {
        return !settings.value("revokeUrl", "").isBlank();
    }

    /**
     * Calls {@code revokeUrl} with the key (same headers as the probe) using {@code revokeMethod} (default DELETE).
     * Any 2xx counts as revoked.
     */
    @Override
    public RevokeResult revoke(SecretValue value, SourceSettings settings) {
        String url = settings.value("revokeUrl", "");
        if (url.isBlank()) {
            return RevokeResult.unsupported();
        }
        Optional<SourceHttp.Result> result = http.send(settings.value("revokeMethod", "DELETE"), url,
                headers(value, settings), null);
        if (result.isEmpty()) {
            return RevokeResult.failed("source could not be reached");
        }
        int status = result.get().status();
        return status >= 200 && status < 300 ? RevokeResult.revoked()
                : RevokeResult.failed("source answered " + status);
    }

    /** The probe's headers: the fixed {@code header.*} ones, then the key in its header. */
    static Map<String, String> headers(SecretValue value, SourceSettings settings) {
        Map<String, String> headers = new LinkedHashMap<>();
        settings.values().forEach((k, v) -> {
            if (k.startsWith(HEADER_PREFIX) && k.length() > HEADER_PREFIX.length() && v != null && !v.isBlank()) {
                headers.put(k.substring(HEADER_PREFIX.length()), v.trim());
            }
        });
        String header = settings.value("authHeader", "Authorization");
        String scheme = scheme(settings);
        String key = value.reveal();
        String credential;
        if (scheme.equalsIgnoreCase("Basic")) {
            credential = "Basic " + Base64.getEncoder().encodeToString(key.getBytes(StandardCharsets.UTF_8));
        } else {
            // "Token token=" style schemes are joined to the key without a space.
            credential = scheme.isBlank() ? key : scheme.endsWith("=") ? scheme + key : scheme + " " + key;
        }
        headers.put(header, credential);
        return headers;
    }

    static Set<Integer> deadStatuses(SourceSettings settings) {
        String configured = settings.value("deadStatuses", "401,403");
        Set<Integer> statuses = new HashSet<>();
        for (String part : configured.split(",")) {
            try {
                statuses.add(Integer.parseInt(part.trim()));
            } catch (NumberFormatException ignored) {
                // A typo in one entry should not stop the others from counting.
            }
        }
        return statuses.isEmpty() ? Set.of(401, 403) : statuses;
    }

    /**
     * The word before the key in the auth header. Not set: {@code Bearer}. Set but empty, or {@code none}: the raw key,
     * for services that expect just the key in a header such as {@code X-API-Key}.
     */
    static String scheme(SourceSettings settings) {
        if (!settings.values().containsKey("authScheme")) {
            return "Bearer";
        }
        String scheme = settings.values().get("authScheme");
        scheme = scheme == null ? "" : scheme.trim();
        return scheme.equalsIgnoreCase("none") ? "" : scheme;
    }
}
