package dev.credroster.source;

import dev.credroster.secretstore.SecretValue;
import dev.credroster.spec.CredentialSpec;
import io.micronaut.serde.ObjectMapper;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * OpenBao and HashiCorp Vault tokens, which share an API. {@code GET /v1/auth/token/lookup-self} reports a token's
 * policies, expiry and entity, so a token is verified against the spec's policies; {@code POST
 * /v1/auth/token/revoke-self} revokes it. The {@code default} policy grants both, so a token without it needs another
 * policy that does.
 *
 * <p>Scopes are policy names. The granted set is the token's own {@code policies} together with the
 * {@code identity_policies} its entity and groups add, since both decide what the token may do. Policy names are
 * free-form; the server stores them in lower case.
 *
 * <p>Both answer 403 to a token that is wrong, expired or revoked, and also to a valid token whose policies do not allow
 * {@code lookup-self}: the two cannot be told apart, so a 403 counts as refused. The guide says so.
 *
 * <p>Settings: the base URL (required) is the server address, for example {@code https://vault.example.com}; a trailing
 * {@code /v1} is accepted. {@code namespace} (optional) is sent as {@code X-Vault-Namespace}.
 */
abstract class VaultFamilySource implements CredentialSource {

    /** A policy name as the server accepts it, lower case. */
    private static final String POLICY = "[a-z0-9][a-z0-9_.@/+=-]*";
    private static final String NAMESPACE = "[A-Za-z0-9][A-Za-z0-9_./-]*";

    private final SourceHttp http;
    private final ObjectMapper json;
    private final SourceDescriptor descriptor;
    private final String name;
    private final String cli;

    /**
     * @param name the product name used in messages ({@code OpenBao} / {@code Vault})
     * @param cli  the command line tool's name, for the guide ({@code bao} / {@code vault})
     */
    protected VaultFamilySource(SourceHttp http, ObjectMapper json, String id, String name, String displayName,
                                String cli) {
        this.http = http;
        this.json = json;
        this.name = name;
        this.cli = cli;
        this.descriptor = new SourceDescriptor(id, displayName, CredentialKind.APP_TOKEN,
                Set.of(Capability.INTROSPECT_SCOPES, Capability.READ_EXPIRY, Capability.REVOKE), Set.of());
    }

    @Override
    public SourceDescriptor descriptor() {
        return descriptor;
    }

    @Override
    public SpecCheck checkSpec(CredentialSpec spec, SourceSettings settings) {
        List<String> problems = new ArrayList<>();
        if (settings.baseUrl() == null || settings.baseUrl().isBlank()) {
            problems.add("set the " + name + " address (base URL) on the source before adding specs");
        }
        if (!namespace(settings).isEmpty() && !namespace(settings).matches(NAMESPACE)) {
            problems.add("the namespace setting is not a " + name + " namespace path");
        }
        for (String scope : spec.scopeSet()) {
            if (!scope.equals(scope.toLowerCase(java.util.Locale.ROOT))) {
                problems.add(name + " stores policy names in lower case, so write "
                        + scope.toLowerCase(java.util.Locale.ROOT));
            } else if (!scope.matches(POLICY)) {
                problems.add("not a " + name + " policy name: " + scope);
            }
        }
        if (spec.scopeSet().isEmpty()) {
            problems.add("name the token's policies in the scopes (include default if tokens keep it)");
        }
        return SpecCheck.problems(problems);
    }

    @Override
    public List<GuideStep> guide(CredentialSpec spec, SourceSettings settings) {
        Set<String> policies = spec.scopeSet();
        StringBuilder command = new StringBuilder(cli + " token create");
        policies.stream().filter(p -> !p.equals("default")).forEach(p -> command.append(" -policy=").append(p));
        if (!policies.contains("default")) {
            command.append(" -no-default-policy");
        }
        if (!namespace(settings).isEmpty()) {
            command.append(" -namespace=").append(namespace(settings));
        }
        List<GuideStep> steps = new ArrayList<>();
        if (spec.instructions() != null && !spec.instructions().isBlank()) {
            steps.add(new GuideStep.Instructions(spec.instructions()));
        }
        steps.add(new GuideStep.Instructions("Create a " + name + " token with exactly these policies: "
                + String.join(", ", policies) + ". Policies added by its identity count too; extra policies will be "
                + "rejected. For example: " + command));
        if (!policies.contains("default")) {
            steps.add(new GuideStep.Instructions("Without the default policy, one of the token's policies must allow "
                    + "read on auth/token/lookup-self (and update on auth/token/revoke-self), or Credroster sees the "
                    + "token as refused."));
        }
        steps.add(new GuideStep.Instructions("Copy the token and paste it below."));
        return steps;
    }

    @Override
    public Inspection inspect(SecretValue value, SourceSettings settings) {
        if (settings.baseUrl() == null || settings.baseUrl().isBlank()) {
            return Inspection.unknown("the " + name + " address is not configured");
        }
        if (!namespace(settings).isEmpty() && !namespace(settings).matches(NAMESPACE)) {
            return Inspection.unknown("the namespace setting is not a " + name + " namespace path");
        }
        Optional<SourceHttp.Result> result = http.get(apiBase(settings) + "/auth/token/lookup-self",
                headers(value, settings));
        if (result.isEmpty()) {
            return Inspection.unknown(name + " could not be reached");
        }
        SourceHttp.Result r = result.get();
        if (r.status() == 403 || r.status() == 401) {
            return Inspection.dead(name + " refused the token (" + r.status() + "): it is invalid, expired or "
                    + "revoked, or its policies do not allow auth/token/lookup-self");
        }
        if (r.status() != 200) {
            return Inspection.unknown(name + " answered " + r.status());
        }
        Map<String, Object> data;
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> envelope = json.readValue(r.body(), Map.class);
            if (envelope == null || !(envelope.get("data") instanceof Map<?, ?> d)) {
                return Inspection.unknown(name + "'s answer could not be read");
            }
            @SuppressWarnings("unchecked")
            Map<String, Object> typed = (Map<String, Object>) d;
            data = typed;
        } catch (IOException | RuntimeException e) {
            return Inspection.unknown(name + "'s answer could not be read");
        }
        Set<String> policies = new LinkedHashSet<>();
        addAll(policies, data.get("policies"));
        addAll(policies, data.get("identity_policies"));
        Optional<String> entity = text(data.get("entity_id"));
        Optional<String> displayName = text(data.get("display_name"));
        // Tokens with an entity are matched on it; others (a root or orphan token) have only their display name.
        Optional<String> subject = entity.map(id -> "entity " + id).or(() -> displayName);
        return Inspection.live(Optional.of(policies), CloudflareSource.instant(data.get("expire_time")), subject)
                .withAccountName(displayName);
    }

    /** {@code POST /v1/auth/token/revoke-self}: answers 204. Batch tokens cannot be revoked and get an error. */
    @Override
    public RevokeResult revoke(SecretValue value, SourceSettings settings) {
        if (settings.baseUrl() == null || settings.baseUrl().isBlank()) {
            return RevokeResult.failed("the " + name + " address is not configured");
        }
        Optional<SourceHttp.Result> result = http.send("POST", apiBase(settings) + "/auth/token/revoke-self",
                headers(value, settings), null);
        if (result.isEmpty()) {
            return RevokeResult.failed(name + " could not be reached");
        }
        int status = result.get().status();
        if (status == 204 || status == 200) {
            return RevokeResult.revoked();
        }
        return RevokeResult.failed(name + " answered " + status);
    }

    @Override
    public boolean canRevoke(SourceSettings settings) {
        return settings.baseUrl() != null && !settings.baseUrl().isBlank();
    }

    private static Map<String, String> headers(SecretValue value, SourceSettings settings) {
        Map<String, String> headers = new HashMap<>();
        headers.put("X-Vault-Token", value.reveal());
        if (!namespace(settings).isEmpty()) {
            headers.put("X-Vault-Namespace", namespace(settings));
        }
        return headers;
    }

    private static void addAll(Set<String> into, Object list) {
        if (list instanceof Collection<?> items) {
            items.forEach(p -> into.add(String.valueOf(p)));
        }
    }

    private static Optional<String> text(Object value) {
        return value == null || value.toString().isBlank() ? Optional.empty() : Optional.of(value.toString());
    }

    private static String namespace(SourceSettings settings) {
        String ns = settings.value("namespace", "").trim();
        return ns.endsWith("/") ? ns.substring(0, ns.length() - 1) : ns;
    }

    private static String apiBase(SourceSettings settings) {
        String base = settings.baseUrl().trim();
        base = base.endsWith("/") ? base.substring(0, base.length() - 1) : base;
        return base.endsWith("/v1") ? base : base + "/v1";
    }
}
