package dev.credroster.source;

import dev.credroster.secretstore.SecretValue;
import dev.credroster.spec.CredentialSpec;
import io.micronaut.serde.ObjectMapper;
import jakarta.inject.Singleton;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Cloudflare API tokens, user-owned or account-owned. Any token may call {@code GET /user/tokens/verify} (or
 * {@code GET /accounts/{id}/tokens/verify} for an account-owned token), which reports its id, status and expiry. A
 * token's permissions are only readable with {@code GET /user/tokens/{id}} (or the account equivalent), which needs
 * the token to hold "API Tokens Read" ("Account API Tokens Read" for account-owned tokens). So a token that can read
 * itself is verified against the spec's permission groups; one that cannot is attested.
 *
 * <p>Scopes are Cloudflare permission group names as the dashboard shows them, for example {@code Zone Read} or
 * {@code DNS Write}. Cloudflare has hundreds and adds more, so they are free-form. Only permission groups of
 * {@code allow} policies count; which zones or accounts a policy covers is not checked.
 *
 * <p>Settings: {@code accountId} (optional) for account-owned tokens; the base URL defaults to
 * {@code https://api.cloudflare.com/client/v4}. A token cannot revoke itself without "API Tokens Write", so Credroster
 * does not revoke Cloudflare tokens.
 */
@Singleton
public class CloudflareSource implements CredentialSource {

    public static final String ID = "cloudflare";
    private static final String DEFAULT_API = "https://api.cloudflare.com/client/v4";

    /** Permission groups that let a token read its own details, so its permissions can be verified. */
    static final Set<String> SELF_READ = Set.of("API Tokens Read", "API Tokens Write", "Account API Tokens Read",
            "Account API Tokens Write");

    /** Cloudflare answers a malformed or unknown token with 400 (bad Authorization header), 401 or 403. */
    private static final Set<Integer> REFUSED = Set.of(400, 401, 403);

    private static final SourceDescriptor DESCRIPTOR = new SourceDescriptor(ID, "Cloudflare", CredentialKind.API_KEY,
            Set.of(Capability.GUIDED_DEEPLINK, Capability.INTROSPECT_SCOPES, Capability.READ_EXPIRY), Set.of());

    /** Permission group names by where they apply (User, Account, Zone), for the scope picker. */
    static final Map<String, List<String>> PERMISSION_GROUPS = permissionGroups();

    private final SourceHttp http;
    private final ObjectMapper json;

    public CloudflareSource(SourceHttp http, ObjectMapper json) {
        this.http = http;
        this.json = json;
    }

    @Override
    public SourceDescriptor descriptor() {
        return DESCRIPTOR;
    }

    @Override
    public Map<String, List<String>> scopeSuggestions() {
        return PERMISSION_GROUPS;
    }

    /** Reads {@code cloudflare-permission-groups.txt}: {@code ## Group} lines, then one name per line. */
    private static Map<String, List<String>> permissionGroups() {
        Map<String, List<String>> groups = new java.util.LinkedHashMap<>();
        try (java.io.InputStream in = CloudflareSource.class.getResourceAsStream("cloudflare-permission-groups.txt")) {
            if (in == null) {
                return Map.of();
            }
            List<String> current = null;
            for (String line : new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\\R")) {
                String text = line.strip();
                if (text.startsWith("## ")) {
                    current = new ArrayList<>();
                    groups.put(text.substring(3).strip(), current);
                } else if (!text.isEmpty() && !text.startsWith("#") && current != null && !current.contains(text)) {
                    current.add(text);
                }
            }
        } catch (IOException e) {
            return Map.of();
        }
        Map<String, List<String>> frozen = new java.util.LinkedHashMap<>();
        groups.forEach((group, names) -> frozen.put(group, List.copyOf(names)));
        return java.util.Collections.unmodifiableMap(frozen);
    }

    @Override
    public SpecCheck checkSpec(CredentialSpec spec, SourceSettings settings) {
        List<String> problems = new ArrayList<>();
        String account = accountId(settings);
        if (!account.isEmpty() && !account.matches("[0-9a-f]{32}")) {
            problems.add("the Cloudflare accountId setting must be the 32-character account id");
        }
        if (!spec.allowUnverified() && spec.scopeSet().stream().noneMatch(SELF_READ::contains)) {
            problems.add("a Cloudflare token can only report its permissions when it has API Tokens Read (Account API "
                    + "Tokens Read for account-owned tokens): add it to the scopes, or accept credentials the source "
                    + "cannot verify");
        }
        spec.scopeSet().stream().filter(s -> !s.matches("[A-Za-z0-9][A-Za-z0-9 .:&()/_-]*"))
                .forEach(s -> problems.add("not a Cloudflare permission group name: " + s));
        return SpecCheck.problems(problems);
    }

    @Override
    public List<GuideStep> guide(CredentialSpec spec, SourceSettings settings) {
        String account = accountId(settings);
        String page = account.isEmpty() ? "https://dash.cloudflare.com/profile/api-tokens"
                : "https://dash.cloudflare.com/" + encode(account) + "/api-tokens";
        String scopes = String.join(", ", spec.scopeSet());
        List<GuideStep> steps = new ArrayList<>();
        if (spec.instructions() != null && !spec.instructions().isBlank()) {
            steps.add(new GuideStep.Instructions(spec.instructions()));
        }
        steps.add(new GuideStep.Instructions(scopes.isEmpty()
                ? "Create a Cloudflare API token (not the global API key)."
                : "Create a Cloudflare API token (not the global API key) with exactly these permissions: " + scopes
                        + ". Extra permissions will be rejected."));
        steps.add(new GuideStep.DeepLink(account.isEmpty() ? "Open Cloudflare's API tokens page"
                : "Open the account's API tokens page", page));
        steps.add(new GuideStep.Instructions("Copy the token and paste it below."));
        return steps;
    }

    @Override
    public Inspection inspect(SecretValue value, SourceSettings settings) {
        Map<String, String> auth = Map.of("Authorization", "Bearer " + value.reveal());
        String account = accountId(settings);
        if (!account.isEmpty() && !account.matches("[0-9a-f]{32}")) {
            return Inspection.unknown("the Cloudflare accountId setting is not a 32-character account id");
        }
        // Account-owned tokens verify under their account; user tokens under /user. Try the configured kind first.
        List<String> owners = account.isEmpty() ? List.of("/user") : List.of("/accounts/" + account, "/user");
        boolean refused = false;
        for (String owner : owners) {
            Optional<SourceHttp.Result> result = http.get(apiBase(settings) + owner + "/tokens/verify", auth);
            if (result.isEmpty()) {
                return Inspection.unknown("Cloudflare could not be reached");
            }
            SourceHttp.Result r = result.get();
            if (REFUSED.contains(r.status())) {
                refused = true;
                continue;
            }
            if (r.status() != 200) {
                return Inspection.unknown("Cloudflare answered " + r.status());
            }
            return verified(r.body(), owner, auth, settings);
        }
        return refused ? Inspection.dead("Cloudflare rejected the token")
                : Inspection.unknown("Cloudflare gave no answer");
    }

    private Inspection verified(String body, String owner, Map<String, String> auth, SourceSettings settings) {
        Optional<Map<String, Object>> token = result(body);
        if (token.isEmpty()) {
            return Inspection.unknown("Cloudflare's answer could not be read");
        }
        Object status = token.get().get("status");
        if (!"active".equals(status)) {
            return Inspection.dead("Cloudflare reports the token as " + (status == null ? "not active" : status));
        }
        Optional<Instant> expiry = instant(token.get().get("expires_on"));
        Object id = token.get().get("id");
        if (id == null || !id.toString().matches("[0-9a-zA-Z]{1,64}")) {
            return Inspection.live(Optional.empty(), expiry, Optional.empty());
        }
        return Inspection.live(permissions(owner, id.toString(), auth, settings), expiry, Optional.empty());
    }

    /** The token's allowed permission groups, when it may read its own details; empty otherwise. */
    private Optional<Set<String>> permissions(String owner, String id, Map<String, String> auth,
                                              SourceSettings settings) {
        Optional<SourceHttp.Result> result = http.get(apiBase(settings) + owner + "/tokens/" + id, auth);
        if (result.isEmpty() || result.get().status() != 200) {
            return Optional.empty();
        }
        Optional<Map<String, Object>> token = result(result.get().body());
        if (token.isEmpty() || !(token.get().get("policies") instanceof Collection<?> policies)) {
            return Optional.empty();
        }
        Set<String> granted = new LinkedHashSet<>();
        for (Object p : policies) {
            if (p instanceof Map<?, ?> policy && "allow".equals(policy.get("effect"))
                    && policy.get("permission_groups") instanceof Collection<?> groups) {
                for (Object g : groups) {
                    if (g instanceof Map<?, ?> group && group.get("name") != null) {
                        granted.add(group.get("name").toString());
                    }
                }
            }
        }
        return Optional.of(granted);
    }

    /** The {@code result} object of a Cloudflare envelope. */
    private Optional<Map<String, Object>> result(String body) {
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> envelope = json.readValue(body, Map.class);
            if (envelope != null && envelope.get("result") instanceof Map<?, ?> r) {
                @SuppressWarnings("unchecked")
                Map<String, Object> result = (Map<String, Object>) r;
                return Optional.of(result);
            }
            return Optional.empty();
        } catch (IOException | RuntimeException e) {
            return Optional.empty();
        }
    }

    static Optional<Instant> instant(Object value) {
        if (value == null || value.toString().isBlank()) {
            return Optional.empty();
        }
        try {
            return Optional.of(Instant.parse(value.toString()));
        } catch (DateTimeParseException e) {
            return Optional.empty();
        }
    }

    private static String accountId(SourceSettings settings) {
        return settings.value("accountId", "").trim().toLowerCase(java.util.Locale.ROOT);
    }

    private static String apiBase(SourceSettings settings) {
        String base = settings.baseUrl() == null ? DEFAULT_API : settings.baseUrl();
        return base.endsWith("/") ? base.substring(0, base.length() - 1) : base;
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
