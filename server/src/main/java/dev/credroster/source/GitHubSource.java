package dev.credroster.source;

import dev.credroster.secretstore.SecretValue;
import dev.credroster.spec.CredentialSpec;
import io.micronaut.serde.ObjectMapper;
import jakarta.inject.Singleton;

import java.io.IOException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/**
 * GitHub classic personal access tokens. Classic tokens report their scopes in the {@code X-OAuth-Scopes} header, so
 * they can be verified. Fine-grained tokens use permissions instead of scopes and do not send the header, so they are
 * {@code UNVERIFIABLE}. The base URL setting supports GitHub Enterprise (e.g. {@code https://ghe.example.com/api/v3}).
 */
@Singleton
public class GitHubSource implements CredentialSource {

    public static final String ID = "github";
    private static final String DEFAULT_API = "https://api.github.com";
    private static final DateTimeFormatter EXPIRY = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss 'UTC'");

    private static final Set<String> SCOPES = new TreeSet<>(List.of(
            "repo", "repo:status", "repo_deployment", "public_repo", "repo:invite", "security_events", "workflow",
            "write:packages", "read:packages", "delete:packages", "admin:org", "write:org", "read:org",
            "manage_runners:org", "admin:public_key", "write:public_key", "read:public_key", "admin:repo_hook",
            "write:repo_hook", "read:repo_hook", "admin:org_hook", "gist", "notifications", "user", "read:user",
            "user:email", "user:follow", "delete_repo", "write:discussion", "read:discussion", "admin:enterprise",
            "manage_runners:enterprise", "manage_billing:enterprise", "read:enterprise", "audit_log",
            "read:audit_log", "codespace", "copilot", "project", "read:project", "admin:gpg_key", "write:gpg_key",
            "read:gpg_key", "admin:ssh_signing_key", "write:ssh_signing_key", "read:ssh_signing_key"));

    /**
     * Scopes that include narrower ones, as GitHub's token page nests them. GitHub reports a parent on its own (a token
     * with "repo" says "repo", not "repo, repo:status, ..."), so a spec never names a parent and one of its children.
     */
    static final Map<String, List<String>> SCOPE_GROUPS = orderedGroups(
            "repo", List.of("repo:status", "repo_deployment", "public_repo", "repo:invite", "security_events"),
            "write:packages", List.of("read:packages"),
            "admin:org", List.of("write:org", "read:org", "manage_runners:org"),
            "admin:public_key", List.of("write:public_key", "read:public_key"),
            "admin:repo_hook", List.of("write:repo_hook", "read:repo_hook"),
            "user", List.of("read:user", "user:email", "user:follow"),
            "write:discussion", List.of("read:discussion"),
            "admin:enterprise", List.of("manage_runners:enterprise", "manage_billing:enterprise", "read:enterprise"),
            "audit_log", List.of("read:audit_log"),
            "project", List.of("read:project"),
            "admin:gpg_key", List.of("write:gpg_key", "read:gpg_key"),
            "admin:ssh_signing_key", List.of("write:ssh_signing_key", "read:ssh_signing_key"));

    private static Map<String, List<String>> orderedGroups(Object... pairs) {
        Map<String, List<String>> groups = new java.util.LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            @SuppressWarnings("unchecked")
            List<String> children = (List<String>) pairs[i + 1];
            groups.put((String) pairs[i], children);
        }
        return java.util.Collections.unmodifiableMap(groups);
    }

    /** The parent scope that includes this one, if any. */
    public static Optional<String> parentOf(String scope) {
        return SCOPE_GROUPS.entrySet().stream().filter(e -> e.getValue().contains(scope)).map(Map.Entry::getKey)
                .findFirst();
    }

    private static final SourceDescriptor DESCRIPTOR = new SourceDescriptor(ID, "GitHub",
            CredentialKind.PAT,
            Set.of(Capability.GUIDED_DEEPLINK, Capability.INTROSPECT_SCOPES, Capability.READ_EXPIRY,
                    Capability.REVOKE),
            Set.copyOf(SCOPES));

    private final SourceHttp http;
    private final ObjectMapper json;

    public GitHubSource(SourceHttp http, ObjectMapper json) {
        this.http = http;
        this.json = json;
    }

    @Override
    public SourceDescriptor descriptor() {
        return DESCRIPTOR;
    }

    @Override
    public Map<String, List<String>> scopeGroups() {
        return SCOPE_GROUPS;
    }

    @Override
    public SpecCheck checkSpec(CredentialSpec spec, SourceSettings settings) {
        List<String> problems = new java.util.ArrayList<>(spec.scopeSet().stream().filter(s -> !SCOPES.contains(s))
                .map(s -> "unknown GitHub scope: " + s).toList());
        for (String scope : spec.scopeSet()) {
            parentOf(scope).filter(spec.scopeSet()::contains).ifPresent(parent -> problems.add(parent
                    + " already includes " + scope + ", and GitHub reports only " + parent
                    + ": choose one of them"));
        }
        return SpecCheck.problems(problems);
    }

    @Override
    public List<GuideStep> guide(CredentialSpec spec, SourceSettings settings) {
        String scopes = String.join(",", spec.scopeSet());
        String url = webBase(settings) + "/settings/tokens/new?description="
                + java.net.URLEncoder.encode("Credroster: " + spec.name(), java.nio.charset.StandardCharsets.UTF_8)
                + "&scopes=" + java.net.URLEncoder.encode(scopes, java.nio.charset.StandardCharsets.UTF_8);
        return List.of(
                new GuideStep.Instructions("Create a classic personal access token with exactly these scopes: "
                        + (scopes.isEmpty() ? "(none)" : scopes) + ". Extra scopes will be rejected."),
                new GuideStep.DeepLink("Open GitHub with the scopes prefilled", url),
                new GuideStep.Instructions("Copy the token and paste it below."));
    }

    @Override
    public Inspection inspect(SecretValue value, SourceSettings settings) {
        Optional<SourceHttp.Result> result = http.get(apiBase(settings) + "/user", Map.of(
                "Authorization", "Bearer " + value.reveal(),
                "Accept", "application/vnd.github+json"));
        if (result.isEmpty()) {
            return Inspection.unknown("GitHub could not be reached");
        }
        SourceHttp.Result r = result.get();
        if (r.status() == 401) {
            return Inspection.dead("GitHub rejected the token (401)");
        }
        if (r.status() != 200) {
            // GitHub explains a 403 (rate limit, missing User-Agent, IP allow list) in the body's "message".
            return Inspection.unknown("GitHub answered " + r.status() + message(r.body()).map(m -> ": " + m).orElse(""));
        }
        Optional<Set<String>> scopes = r.header("x-oauth-scopes").map(GitHubSource::parseScopes);
        Optional<Instant> expiry = r.header("github-authentication-token-expiration").flatMap(GitHubSource::parseExpiry);
        return Inspection.live(scopes, expiry, login(r.body()));
    }

    private Optional<String> login(String body) {
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> user = json.readValue(body, Map.class);
            return Optional.ofNullable(user.get("login")).map(Object::toString);
        } catch (IOException | RuntimeException e) {
            return Optional.empty();
        }
    }

    /**
     * Revokes through GitHub's credential revocation API, which takes any classic or fine-grained token without
     * authentication and answers 202 without saying whether the token existed. So the outcome is "requested"; the
     * next check sees whether GitHub now refuses the token.
     */
    @Override
    public RevokeResult revoke(SecretValue value, SourceSettings settings) {
        String body;
        try {
            body = json.writeValueAsString(Map.of("credentials", List.of(value.reveal())));
        } catch (IOException e) {
            return RevokeResult.failed("could not build the request");
        }
        Optional<SourceHttp.Result> result = http.send("POST", apiBase(settings) + "/credentials/revoke",
                Map.of("Accept", "application/vnd.github+json", "X-GitHub-Api-Version", "2022-11-28"), body);
        if (result.isEmpty()) {
            return RevokeResult.failed("GitHub could not be reached");
        }
        int status = result.get().status();
        if (status == 202 || status == 200 || status == 204) {
            return RevokeResult.requested();
        }
        return RevokeResult.failed("GitHub answered " + status + message(result.get().body()).map(m -> ": " + m)
                .orElse(""));
    }

    private Optional<String> message(String body) {
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> error = json.readValue(body, Map.class);
            return Optional.ofNullable(error.get("message")).map(Object::toString);
        } catch (IOException | RuntimeException e) {
            return body == null || body.isBlank() ? Optional.empty()
                    : Optional.of(body.length() > 200 ? body.substring(0, 200) : body);
        }
    }

    static Set<String> parseScopes(String header) {
        Set<String> scopes = new LinkedHashSet<>();
        Arrays.stream(header.split(",")).map(String::trim).filter(s -> !s.isEmpty()).forEach(scopes::add);
        return scopes;
    }

    static Optional<Instant> parseExpiry(String header) {
        try {
            return Optional.of(LocalDateTime.parse(header.trim(), EXPIRY).toInstant(ZoneOffset.UTC));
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
        if (api.equals(DEFAULT_API)) {
            return "https://github.com";
        }
        return api.endsWith("/api/v3") ? api.substring(0, api.length() - "/api/v3".length()) : api;
    }
}
