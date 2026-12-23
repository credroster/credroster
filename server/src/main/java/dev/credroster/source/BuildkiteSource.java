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
 * Buildkite API access tokens. Any token may call {@code GET /v2/access-token}, which reports its scopes, expiry
 * ({@code expires_at}, null for tokens that do not expire) and owner, so a token is verified against the spec's
 * scopes; {@code DELETE /v2/access-token} revokes it (204). The source account is the owner's email, since the answer
 * carries no user id.
 *
 * <p>Not checked: which organization the token may use and its allowed IP addresses; Buildkite does not report them.
 * The base URL defaults to {@code https://api.buildkite.com}.
 */
@Singleton
public class BuildkiteSource implements CredentialSource {

    public static final String ID = "buildkite";
    private static final String DEFAULT_API = "https://api.buildkite.com";

    /** REST scopes from Buildkite's token scopes reference, and {@code graphql} for GraphQL access. */
    private static final Set<String> SCOPES = new TreeSet<>(List.of(
            "read_pipelines", "write_pipelines", "read_builds", "write_builds", "read_build_logs",
            "write_build_logs", "read_job_env", "read_artifacts", "write_artifacts", "read_agents", "write_agents",
            "read_clusters", "write_clusters", "read_pipeline_templates", "write_pipeline_templates", "read_rules",
            "write_rules", "read_organizations", "write_organizations", "read_organization_invitations",
            "write_organization_invitations", "read_organization_settings", "write_organization_settings",
            "read_organization_repository_connections", "read_notification_services",
            "write_notification_services", "read_teams", "write_teams", "read_user", "read_usages",
            "read_audit_events", "read_api_request_logs", "read_spend_alerts", "read_secrets_details",
            "write_secrets", "read_workload_identities", "write_workload_identities", "delete_workload_identities",
            "read_registries", "write_registries", "delete_registries", "read_packages", "write_packages",
            "delete_packages", "read_portals", "write_portals", "read_suites", "write_suites", "read_test_plan",
            "write_test_plan", "read_test_pool", "graphql"));

    private static final SourceDescriptor DESCRIPTOR = new SourceDescriptor(ID, "Buildkite", CredentialKind.API_KEY,
            Set.of(Capability.GUIDED_DEEPLINK, Capability.INTROSPECT_SCOPES, Capability.READ_EXPIRY,
                    Capability.REVOKE),
            Set.copyOf(SCOPES));

    private final SourceHttp http;
    private final ObjectMapper json;

    public BuildkiteSource(SourceHttp http, ObjectMapper json) {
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
                .map(s -> "unknown Buildkite scope: " + s).toList());
    }

    @Override
    public List<GuideStep> guide(CredentialSpec spec, SourceSettings settings) {
        String scopes = String.join(", ", spec.scopeSet());
        List<GuideStep> steps = new ArrayList<>();
        if (spec.instructions() != null && !spec.instructions().isBlank()) {
            steps.add(new GuideStep.Instructions(spec.instructions()));
        }
        steps.add(new GuideStep.Instructions("Create a Buildkite API access token with exactly these scopes: "
                + (scopes.isEmpty() ? "(none)" : scopes) + ". Extra scopes will be rejected. Choose the "
                + "organization it is for, and an expiry."));
        steps.add(new GuideStep.DeepLink("Open Buildkite's API access tokens page",
                "https://buildkite.com/user/api-access-tokens/new"));
        steps.add(new GuideStep.Instructions("Copy the token and paste it below."));
        return steps;
    }

    @Override
    public Inspection inspect(SecretValue value, SourceSettings settings) {
        Optional<SourceHttp.Result> result = http.get(apiBase(settings) + "/v2/access-token", auth(value));
        if (result.isEmpty()) {
            return Inspection.unknown("Buildkite could not be reached");
        }
        SourceHttp.Result r = result.get();
        if (r.status() == 401) {
            return Inspection.dead("Buildkite rejected the token (401)");
        }
        if (r.status() != 200) {
            return Inspection.unknown("Buildkite answered " + r.status());
        }
        Map<String, Object> token;
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> parsed = json.readValue(r.body(), Map.class);
            if (parsed == null || !(parsed.get("scopes") instanceof Collection<?>)) {
                return Inspection.unknown("Buildkite's answer could not be read");
            }
            token = parsed;
        } catch (IOException | RuntimeException e) {
            return Inspection.unknown("Buildkite's answer could not be read");
        }
        Set<String> scopes = new LinkedHashSet<>();
        ((Collection<?>) token.get("scopes")).forEach(s -> scopes.add(String.valueOf(s)));
        Optional<String> email = Optional.empty();
        Optional<String> name = Optional.empty();
        if (token.get("user") instanceof Map<?, ?> user) {
            email = Optional.ofNullable(user.get("email")).map(Object::toString).filter(s -> !s.isBlank());
            name = Optional.ofNullable(user.get("name")).map(Object::toString).filter(s -> !s.isBlank());
        }
        return Inspection.live(Optional.of(scopes), CloudflareSource.instant(token.get("expires_at")), email)
                .withAccountName(name);
    }

    @Override
    public RevokeResult revoke(SecretValue value, SourceSettings settings) {
        Optional<SourceHttp.Result> result = http.send("DELETE", apiBase(settings) + "/v2/access-token",
                auth(value), null);
        if (result.isEmpty()) {
            return RevokeResult.failed("Buildkite could not be reached");
        }
        int status = result.get().status();
        if (status == 204 || status == 200) {
            return RevokeResult.revoked();
        }
        return RevokeResult.failed("Buildkite answered " + status);
    }

    private static Map<String, String> auth(SecretValue value) {
        return Map.of("Authorization", "Bearer " + value.reveal());
    }

    private static String apiBase(SourceSettings settings) {
        String base = settings.baseUrl() == null || settings.baseUrl().isBlank() ? DEFAULT_API : settings.baseUrl();
        base = base.endsWith("/") ? base.substring(0, base.length() - 1) : base;
        return base.endsWith("/v2") ? base.substring(0, base.length() - 3) : base;
    }
}
