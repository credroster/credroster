package dev.credroster.source;

import dev.credroster.secretstore.SecretValue;
import dev.credroster.spec.CredentialSpec;
import io.micronaut.serde.ObjectMapper;
import jakarta.inject.Singleton;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/**
 * Pocket ID API keys (Pocket ID 3.0 and later, which added scoped keys). A key is sent in {@code X-API-Key}.
 *
 * <p>{@code GET /api/users/me} shows the key works and whose it is; it needs {@code account:read}, and a valid key
 * without it gets a 403 that names the missing scope, which counts as live with an unknown account. Pocket ID has no
 * endpoint about the calling key itself: {@code GET /api/api-keys} lists the owner's keys (scope
 * {@code account:api-keys}) without saying which one is calling. So when the list holds exactly one key, that key is
 * the caller and its scopes and expiry are read; otherwise the credential is attested. The spec check asks for
 * {@code account:api-keys} unless attested credentials are accepted.
 *
 * <p>The scopes reported are the ones stored on the key. What it may actually do is those intersected with its owner's
 * role, so the stored set is never narrower than the effective one. Pocket ID's scopes are flat: write does not
 * include read. Keys cannot be revoked through Credroster, since a key cannot reliably learn its own id. The base URL
 * (required) is the Pocket ID address, for example {@code https://id.example.com}.
 */
@Singleton
public class PocketIdSource implements CredentialSource {

    public static final String ID = "pocket-id";
    static final String LIST_KEYS = "account:api-keys";

    /** The scopes an API key can hold. Session-only scopes ({@code account:session}, ...) are left out. */
    private static final Set<String> SCOPES = new TreeSet<>(List.of(
            "account:read", "account:write", "account:passkeys", "account:api-keys", "account:apps",
            "account:audit-logs", "users:read", "users:write", "users:login-codes", "users:invite", "groups:read",
            "groups:write", "clients:read", "clients:write", "claim-mapping-policies:read",
            "claim-mapping-policies:write", "apis:read", "apis:write", "config:read", "config:write",
            "audit-logs:read", "admin-access:write"));

    private static final SourceDescriptor DESCRIPTOR = new SourceDescriptor(ID, "Pocket ID", CredentialKind.API_KEY,
            Set.of(Capability.INTROSPECT_SCOPES, Capability.READ_EXPIRY), Set.copyOf(SCOPES));

    private final SourceHttp http;
    private final ObjectMapper json;

    public PocketIdSource(SourceHttp http, ObjectMapper json) {
        this.http = http;
        this.json = json;
    }

    @Override
    public SourceDescriptor descriptor() {
        return DESCRIPTOR;
    }

    @Override
    public SpecCheck checkSpec(CredentialSpec spec, SourceSettings settings) {
        List<String> problems = new ArrayList<>();
        if (settings.baseUrl() == null || settings.baseUrl().isBlank()) {
            problems.add("set the Pocket ID address (base URL) on the source before adding specs");
        }
        spec.scopeSet().stream().filter(s -> !SCOPES.contains(s))
                .forEach(s -> problems.add("unknown Pocket ID API key scope: " + s));
        if (!spec.allowUnverified() && !spec.scopeSet().contains(LIST_KEYS)) {
            problems.add("a Pocket ID key can only report its scopes when it has " + LIST_KEYS + ": add it to the "
                    + "scopes, or accept credentials the source cannot verify");
        }
        return SpecCheck.problems(problems);
    }

    @Override
    public List<GuideStep> guide(CredentialSpec spec, SourceSettings settings) {
        String scopes = String.join(", ", spec.scopeSet());
        List<GuideStep> steps = new ArrayList<>();
        if (spec.instructions() != null && !spec.instructions().isBlank()) {
            steps.add(new GuideStep.Instructions(spec.instructions()));
        }
        steps.add(new GuideStep.Instructions("In Pocket ID, go to My account → Developers → API keys and create a key "
                + "with exactly these permissions: " + (scopes.isEmpty() ? "(none)" : scopes)
                + ". Extra permissions will be rejected."));
        if (spec.scopeSet().contains(LIST_KEYS)) {
            steps.add(new GuideStep.Instructions("Credroster can only check the key's permissions while it is the "
                    + "only API key on its account. Use an account just for this key, such as a service account."));
        }
        if (settings.baseUrl() != null && !settings.baseUrl().isBlank()) {
            steps.add(new GuideStep.DeepLink("Open Pocket ID", base(settings)));
        }
        steps.add(new GuideStep.Instructions("Copy the key and paste it below."));
        return steps;
    }

    @Override
    public Inspection inspect(SecretValue value, SourceSettings settings) {
        if (settings.baseUrl() == null || settings.baseUrl().isBlank()) {
            return Inspection.unknown("the Pocket ID address is not configured");
        }
        Map<String, String> auth = Map.of("X-API-Key", value.reveal(), "Accept", "application/json");
        Optional<SourceHttp.Result> result = http.get(base(settings) + "/api/users/me", auth);
        if (result.isEmpty()) {
            return Inspection.unknown("Pocket ID could not be reached");
        }
        SourceHttp.Result r = result.get();
        Optional<String> subject = Optional.empty();
        Optional<String> accountName = Optional.empty();
        if (r.status() == 401) {
            return Inspection.dead("Pocket ID rejected the key (401)");
        } else if (r.status() == 403) {
            Optional<Map<String, Object>> problem = object(r.body());
            if (problem.isEmpty() || !missingScope(problem.get())) {
                // Not a missing scope: the owner is disabled, or the key is otherwise refused.
                return Inspection.dead("Pocket ID refused the key (403)"
                        + problem.flatMap(p -> text(p.get("detail")).or(() -> text(p.get("title"))))
                                .map(m -> ": " + m).orElse(""));
            }
        } else if (r.status() == 200) {
            Optional<Map<String, Object>> user = object(r.body());
            if (user.isEmpty()) {
                return Inspection.unknown("Pocket ID's answer could not be read");
            }
            subject = text(user.get().get("id")).map(id -> "user " + id);
            accountName = text(user.get().get("username")).or(() -> text(user.get().get("email")));
        } else {
            return Inspection.unknown("Pocket ID answered " + r.status());
        }
        Optional<Map<?, ?>> self = onlyKey(auth, settings);
        Optional<Set<String>> scopes = self.flatMap(k -> k.get("scopes") instanceof Collection<?> list
                ? Optional.of(toSet(list)) : Optional.empty());
        return Inspection.live(scopes, self.flatMap(k -> CloudflareSource.instant(k.get("expiresAt"))), subject)
                .withAccountName(accountName);
    }

    /** The owner's only API key, which must then be the caller; empty when that cannot be known. */
    private Optional<Map<?, ?>> onlyKey(Map<String, String> auth, SourceSettings settings) {
        Optional<SourceHttp.Result> result = http.get(base(settings)
                + "/api/api-keys?pagination%5Blimit%5D=2", auth);
        if (result.isEmpty() || result.get().status() != 200) {
            return Optional.empty();
        }
        Optional<Map<String, Object>> page = object(result.get().body());
        if (page.isEmpty() || !(page.get().get("data") instanceof Collection<?> keys) || keys.size() != 1) {
            return Optional.empty();
        }
        if (page.get().get("pagination") instanceof Map<?, ?> pagination
                && pagination.get("totalItems") instanceof Number total && total.intValue() != 1) {
            return Optional.empty();
        }
        Object key = keys.iterator().next();
        return key instanceof Map<?, ?> k ? Optional.of(k) : Optional.empty();
    }

    /** Pocket ID's problem answer for a missing scope names it in {@code details.required_scope}. */
    private static boolean missingScope(Map<String, Object> problem) {
        return problem.get("details") instanceof Map<?, ?> details && details.get("required_scope") != null;
    }

    private Optional<Map<String, Object>> object(String body) {
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> parsed = json.readValue(body, Map.class);
            return Optional.ofNullable(parsed);
        } catch (IOException | RuntimeException e) {
            return Optional.empty();
        }
    }

    private static Set<String> toSet(Collection<?> list) {
        Set<String> out = new LinkedHashSet<>();
        list.forEach(s -> out.add(String.valueOf(s)));
        return out;
    }

    private static Optional<String> text(Object value) {
        return value == null || value.toString().isBlank() ? Optional.empty() : Optional.of(value.toString());
    }

    private static String base(SourceSettings settings) {
        String base = settings.baseUrl().trim();
        base = base.endsWith("/") ? base.substring(0, base.length() - 1) : base;
        return base.endsWith("/api") ? base.substring(0, base.length() - 4) : base;
    }
}
