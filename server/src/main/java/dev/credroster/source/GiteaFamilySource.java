package dev.credroster.source;

import dev.credroster.secretstore.SecretValue;
import dev.credroster.spec.CredentialSpec;
import io.micronaut.core.type.Argument;
import io.micronaut.serde.ObjectMapper;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Gitea access tokens and Forgejo's, which has the same API. Credroster can tell that a token works and which account it
 * belongs to. A token cannot revoke itself (deleting one needs the owner's password, not a token), so revoking is left
 * to the admin, who is told which tokens to revoke.
 *
 * <p>The check is {@code GET /user}. It answers 200 for a token with the {@code read:user} scope, and 401 for a token
 * that is wrong, deleted or whose owner is gone. A valid token without {@code read:user} still answers, with a 403 that
 * names the scope it lacked: that is a working token whose account cannot be read, not a dead one. The base URL setting
 * is the instance's API root (for example {@code https://git.example.com/api/v1}); empty means the source's public
 * instance.
 *
 * <p>Whether a token's scopes can be read differs between the two, so {@link #introspectsScopes} is set per subclass.
 * On Gitea listing a token's scopes needs the owner's password (basic auth), which Credroster never has, so Gitea
 * credentials are always attested. Forgejo (recent versions) lets a token list its own tokens, so Credroster reads the
 * matching token's scopes and verifies them; an older Forgejo that still refuses falls back to attested. See
 * {@link #introspectScopes}.
 *
 * <p>{@link GiteaSource} and {@link ForgejoSource} differ in their id, display name, default instance and whether they
 * introspect scopes.
 */
abstract class GiteaFamilySource implements CredentialSource {

    private static final String API_PATH = "/api/v1";

    private final SourceHttp http;
    private final ObjectMapper json;
    private final SourceDescriptor descriptor;
    private final String name;
    private final String defaultApi;
    private final Map<String, List<String>> scopeGroups;

    /**
     * @param name         the product name used in messages ({@code Gitea} / {@code Forgejo})
     * @param defaultApi   the public instance's API root, used when no base URL is configured
     * @param capabilities what this source can do; {@link Capability#INTROSPECT_SCOPES} turns on scope verification
     * @param knownScopes  the scopes a spec may declare (empty when the source does not verify scopes)
     * @param scopeGroups  how the scope picker nests those scopes
     */
    protected GiteaFamilySource(SourceHttp http, ObjectMapper json, String id, String name, String defaultApi,
                                Set<Capability> capabilities, Set<String> knownScopes,
                                Map<String, List<String>> scopeGroups) {
        this.http = http;
        this.json = json;
        this.name = name;
        this.defaultApi = defaultApi;
        this.scopeGroups = scopeGroups;
        this.descriptor = new SourceDescriptor(id, name, CredentialKind.PAT, capabilities, knownScopes);
    }

    @Override
    public SourceDescriptor descriptor() {
        return descriptor;
    }

    @Override
    public Map<String, List<String>> scopeGroups() {
        return scopeGroups;
    }

    private boolean introspectsScopes() {
        return descriptor.supports(Capability.INTROSPECT_SCOPES);
    }

    @Override
    public SpecCheck checkSpec(CredentialSpec spec, SourceSettings settings) {
        if (!introspectsScopes()) {
            // Scopes cannot be read, so specs carry none (the spec service drops them) and always accept attested.
            return SpecCheck.ok();
        }
        Set<String> declared = spec.scopeSet();
        List<String> problems = new java.util.ArrayList<>(declared.stream()
                .filter(s -> !ForgejoScopes.VALID.contains(s)).map(s -> "unknown " + name + " scope: " + s).toList());
        if (problems.isEmpty()) {
            // A token reports its scopes in the collapsed form Gitea stores, so the spec must name that same form or no
            // token could ever match it exactly.
            Set<String> canonical = ForgejoScopes.normalize(declared);
            if (!canonical.equals(declared)) {
                problems.add(name + " reports these scopes as " + ForgejoScopes.describe(canonical)
                        + " (write includes read, and some scopes include others), so declare exactly those");
            }
        }
        if (problems.isEmpty() && !spec.allowUnverified() && !readsUser(ForgejoScopes.normalize(declared))) {
            // Without read:user the check cannot see whose token it is or list its scopes, so every token would be
            // rejected as unverifiable.
            problems.add(name + " needs the read:user scope to verify a token: add read:user to the scopes, or allow "
                    + "unverified credentials");
        }
        return SpecCheck.problems(problems);
    }

    private static boolean readsUser(Set<String> canonical) {
        return canonical.contains("read:user") || canonical.contains("write:user")
                || canonical.contains(ForgejoScopes.ALL);
    }

    @Override
    public List<GuideStep> guide(CredentialSpec spec, SourceSettings settings) {
        if (introspectsScopes()) {
            Set<String> scopes = spec == null ? Set.of() : spec.scopeSet();
            return List.of(
                    new GuideStep.Instructions("Create an access token with exactly these scopes: "
                            + (scopes.isEmpty() ? "(none)" : ForgejoScopes.describe(scopes)) + ". " + name
                            + " reports a token's scopes, so Credroster checks they match: extra scopes make the "
                            + "credential degraded."),
                    new GuideStep.DeepLink("Open " + name + "'s access tokens page", webBase(settings)
                            + "/user/settings/applications"),
                    new GuideStep.Instructions("Copy the token (shown once) and paste it below."));
        }
        return List.of(
                new GuideStep.Instructions("Create an access token with only the permissions the application needs. "
                        + name + " cannot check which, so Credroster records the credential as attested."),
                new GuideStep.DeepLink("Open " + name + "'s access tokens page", webBase(settings)
                        + "/user/settings/applications"),
                new GuideStep.Instructions("Copy the token (shown once) and paste it below."));
    }

    @Override
    public Inspection inspect(SecretValue value, SourceSettings settings) {
        Optional<SourceHttp.Result> result = http.get(apiBase(settings) + "/user",
                Map.of("Authorization", "token " + value.reveal(), "Accept", "application/json"));
        if (result.isEmpty()) {
            return Inspection.unknown(name + " could not be reached");
        }
        SourceHttp.Result r = result.get();
        if (r.status() == 401) {
            return Inspection.dead(name + " rejected the token (401)");
        }
        if (r.status() == 403 && r.body() != null && r.body().contains("required scope")) {
            // Valid, but it lacks read:user, so there is no way to see whose it is or to list its scopes.
            return new Inspection(Liveness.LIVE, Optional.empty(), Optional.empty(), Optional.empty(),
                    "the token lacks the read:user scope, which " + name + " needs to show whose token it is and "
                            + "which scopes it has");
        }
        if (r.status() != 200) {
            return Inspection.unknown(name + " answered " + r.status());
        }
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> user = json.readValue(r.body(), Map.class);
            // The numeric id, not the login: a login can be renamed, which would look like a different account.
            Optional<String> subject = Optional.ofNullable(user.get("id")).map(id -> "user " + id);
            if (subject.isEmpty()) {
                return Inspection.unknown(name + "'s answer did not say whose token it is");
            }
            Optional<String> login = Optional.ofNullable(user.get("login")).map(Object::toString)
                    .filter(l -> !l.isBlank());
            Optional<Set<String>> scopes = Optional.empty();
            if (introspectsScopes() && login.isPresent()) {
                scopes = introspectScopes(value, login.get(), settings);
            }
            if (introspectsScopes() && scopes.isEmpty()) {
                return new Inspection(Liveness.LIVE, scopes, Optional.empty(), subject,
                        name + " did not list the token's scopes (an older " + name + ", or two tokens share the "
                                + "same last eight characters)", login);
            }
            return Inspection.live(scopes, Optional.empty(), subject).withAccountName(login);
        } catch (IOException | RuntimeException e) {
            return Inspection.unknown(name + "'s answer could not be read");
        }
    }

    /**
     * Reads the token's own scopes by listing the owner's tokens and matching on the last eight characters, which the
     * list reports. Returns empty (so the credential is attested, not failed) whenever that cannot be done: the server
     * refuses the listing to a token (older Forgejo, or Gitea, wants the owner's password), the token lacks the scope
     * to list, no entry matches, or two do. The scopes come back in Gitea's collapsed form, which {@link ForgejoScopes}
     * normalizes again so a match against a spec is exact regardless of the server's version.
     */
    private Optional<Set<String>> introspectScopes(SecretValue value, String login, SourceSettings settings) {
        Optional<SourceHttp.Result> result = http.get(apiBase(settings) + "/users/" + login + "/tokens",
                Map.of("Authorization", "token " + value.reveal(), "Accept", "application/json"));
        if (result.isEmpty() || result.get().status() != 200) {
            return Optional.empty();
        }
        try {
            List<?> tokens = json.readValue(result.get().body(), Argument.listOf(Map.class));
            String reveal = value.reveal();
            String lastEight = reveal.length() <= 8 ? reveal : reveal.substring(reveal.length() - 8);
            Map<?, ?> match = null;
            for (Object token : tokens) {
                if (token instanceof Map<?, ?> m && lastEight.equals(String.valueOf(m.get("token_last_eight")))) {
                    if (match != null) {
                        return Optional.empty(); // two tokens share the last eight: cannot tell them apart.
                    }
                    match = m;
                }
            }
            if (match == null || !(match.get("scopes") instanceof List<?> raw)) {
                return Optional.empty();
            }
            return Optional.of(ForgejoScopes.normalize(raw.stream().map(String::valueOf).toList()));
        } catch (IOException | RuntimeException e) {
            return Optional.empty();
        }
    }

    /** The API root: the setting, with {@code /api/v1} added when only the instance's address was given. */
    private String apiBase(SourceSettings settings) {
        String base = settings.baseUrl() == null || settings.baseUrl().isBlank() ? defaultApi : settings.baseUrl().trim();
        base = base.endsWith("/") ? base.substring(0, base.length() - 1) : base;
        return base.endsWith(API_PATH) ? base : base + API_PATH;
    }

    private String webBase(SourceSettings settings) {
        String api = apiBase(settings);
        return api.substring(0, api.length() - API_PATH.length());
    }
}
