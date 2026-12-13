package dev.credroster.source;

import dev.credroster.secretstore.SecretValue;
import dev.credroster.spec.CredentialSpec;
import io.micronaut.serde.ObjectMapper;
import jakarta.inject.Singleton;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/**
 * GitLab personal, project and group access tokens. GitLab reports a token's own scopes, expiry and state at
 * {@code GET /personal_access_tokens/self} (any token may call it), so GitLab credentials can be verified like GitHub
 * classic tokens, and {@code DELETE /personal_access_tokens/self} revokes the token. The source account recorded is
 * GitLab's numeric user id, because reading the username needs a scope the spec may not grant. The base URL setting
 * supports self-managed GitLab (e.g. {@code https://gitlab.example.com/api/v4}).
 */
@Singleton
public class GitLabSource implements CredentialSource {

    public static final String ID = "gitlab";
    private static final String DEFAULT_API = "https://gitlab.com/api/v4";

    /** Token scopes, from GitLab's access token scopes reference. GitLab reports exactly the scopes selected. */
    private static final Set<String> SCOPES = new TreeSet<>(List.of(
            "api", "read_api", "read_user", "read_repository", "write_repository", "read_registry", "write_registry",
            "read_virtual_registry", "write_virtual_registry", "create_runner", "manage_runner", "ai_features",
            "k8s_proxy", "self_rotate", "admin_mode", "read_service_ping", "sudo"));

    private static final SourceDescriptor DESCRIPTOR = new SourceDescriptor(ID, "GitLab", CredentialKind.PAT,
            Set.of(Capability.GUIDED_DEEPLINK, Capability.INTROSPECT_SCOPES, Capability.READ_EXPIRY,
                    Capability.REVOKE),
            Set.copyOf(SCOPES));

    private final SourceHttp http;
    private final ObjectMapper json;

    public GitLabSource(SourceHttp http, ObjectMapper json) {
        this.http = http;
        this.json = json;
    }

    @Override
    public SourceDescriptor descriptor() {
        return DESCRIPTOR;
    }

    @Override
    public SpecCheck checkSpec(CredentialSpec spec, SourceSettings settings) {
        return SpecCheck.problems(spec.scopeSet().stream().filter(s -> !SCOPES.contains(s))
                .map(s -> "unknown GitLab scope: " + s).toList());
    }

    @Override
    public List<GuideStep> guide(CredentialSpec spec, SourceSettings settings) {
        String scopes = String.join(",", spec.scopeSet());
        String page = webBase(settings) + "/-/user_settings/personal_access_tokens";
        // GitLab prefills the form from name and scopes, but only when at least one scope is given.
        String url = scopes.isEmpty() ? page : page + "?name=" + encode("Credroster: " + spec.name()) + "&scopes="
                + encode(scopes);
        return List.of(
                new GuideStep.Instructions("Create a personal access token with exactly these scopes: "
                        + (scopes.isEmpty() ? "(none)" : scopes) + ". Extra scopes will be rejected."),
                new GuideStep.DeepLink(scopes.isEmpty() ? "Open GitLab's access tokens page"
                        : "Open GitLab with the scopes prefilled", url),
                new GuideStep.Instructions("Copy the token and paste it below."));
    }

    @Override
    public Inspection inspect(SecretValue value, SourceSettings settings) {
        Optional<SourceHttp.Result> result = http.get(apiBase(settings) + "/personal_access_tokens/self",
                Map.of("PRIVATE-TOKEN", value.reveal()));
        if (result.isEmpty()) {
            return Inspection.unknown("GitLab could not be reached");
        }
        SourceHttp.Result r = result.get();
        if (r.status() == 401) {
            return Inspection.dead("GitLab rejected the token (401)");
        }
        if (r.status() != 200) {
            return Inspection.unknown("GitLab answered " + r.status());
        }
        Map<String, Object> token;
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> parsed = json.readValue(r.body(), Map.class);
            token = parsed;
        } catch (IOException | RuntimeException e) {
            return Inspection.unknown("GitLab's answer could not be read");
        }
        if (Boolean.TRUE.equals(token.get("revoked")) || Boolean.FALSE.equals(token.get("active"))) {
            return Inspection.dead("GitLab reports the token as revoked or inactive");
        }
        Set<String> scopes = new LinkedHashSet<>();
        if (token.get("scopes") instanceof Collection<?> list) {
            list.forEach(s -> scopes.add(String.valueOf(s)));
        }
        Optional<String> subject = Optional.ofNullable(token.get("user_id")).map(id -> "user " + id);
        return Inspection.live(Optional.of(scopes), expiry(token.get("expires_at")), subject);
    }

    /** {@code DELETE /personal_access_tokens/self}: the token revokes itself; GitLab answers 204. */
    @Override
    public RevokeResult revoke(SecretValue value, SourceSettings settings) {
        Optional<SourceHttp.Result> result = http.send("DELETE", apiBase(settings) + "/personal_access_tokens/self",
                Map.of("PRIVATE-TOKEN", value.reveal()), null);
        if (result.isEmpty()) {
            return RevokeResult.failed("GitLab could not be reached");
        }
        int status = result.get().status();
        if (status == 204 || status == 200) {
            return RevokeResult.revoked();
        }
        return RevokeResult.failed("GitLab answered " + status);
    }

    /** GitLab gives a date; the token stops working at midnight UTC at the start of it. */
    static Optional<Instant> expiry(Object value) {
        if (value == null || value.toString().isBlank()) {
            return Optional.empty();
        }
        try {
            return Optional.of(LocalDate.parse(value.toString().substring(0, Math.min(10, value.toString().length())))
                    .atStartOfDay(ZoneOffset.UTC).toInstant());
        } catch (DateTimeParseException e) {
            return Optional.empty();
        }
    }

    private static String apiBase(SourceSettings settings) {
        String base = settings.baseUrl() == null ? DEFAULT_API : settings.baseUrl();
        return base.endsWith("/") ? base.substring(0, base.length() - 1) : base;
    }

    private static String webBase(SourceSettings settings) {
        String api = apiBase(settings);
        return api.endsWith("/api/v4") ? api.substring(0, api.length() - "/api/v4".length()) : api;
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
