package dev.credroster.source;

import dev.credroster.secretstore.SecretValue;
import dev.credroster.spec.CredentialSpec;
import io.micronaut.serde.ObjectMapper;
import jakarta.inject.Singleton;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Atlassian Cloud API tokens for Jira and Confluence, classic or scoped. A token is used with HTTP Basic auth together
 * with its account's email, so the value is pasted as {@code email:token}, the form applications need too.
 *
 * <p>Atlassian does not let a token report its scopes or expiry, and a token cannot revoke itself, so credentials are
 * attested: Credroster checks that the token works and which Atlassian account it belongs to (the {@code accountId}).
 * A classic token is checked at the site ({@code GET /rest/api/3/myself}, or Confluence's
 * {@code /wiki/rest/api/user/current}). Scoped tokens only work through {@code api.atlassian.com/ex/<product>/<cloudId>},
 * so when the site refuses a token, Credroster reads the site's cloud id from {@code /_edge/tenant_info} and asks
 * there. A scoped token needs {@code read:jira-user} (Confluence: {@code read:confluence-user}) to say whose it is; one
 * that lacks it gets a 403, which is treated as unknown rather than dead.
 *
 * <p>Settings: the base URL (required) is the site, for example {@code https://example.atlassian.net};
 * {@code product} is {@code jira} (default) or {@code confluence}.
 */
@Singleton
public class AtlassianSource implements CredentialSource {

    public static final String ID = "atlassian";
    static final String GATEWAY = "https://api.atlassian.com/ex/";
    private static final String UUID = "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}";

    private static final SourceDescriptor DESCRIPTOR = new SourceDescriptor(ID, "Atlassian", CredentialKind.API_KEY,
            Set.of(Capability.GUIDED_DEEPLINK), Set.of());

    private final SourceHttp http;
    private final ObjectMapper json;

    public AtlassianSource(SourceHttp http, ObjectMapper json) {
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
        if (site(settings).isEmpty()) {
            problems.add("set the Atlassian site (base URL, for example https://example.atlassian.net) on the source "
                    + "before adding specs");
        }
        if (product(settings).isEmpty()) {
            problems.add("the Atlassian product setting must be jira or confluence");
        }
        return SpecCheck.problems(problems);
    }

    @Override
    public List<GuideStep> guide(CredentialSpec spec, SourceSettings settings) {
        String product = product(settings).orElse("jira");
        String userScope = product.equals("confluence") ? "read:confluence-user" : "read:jira-user";
        List<GuideStep> steps = new ArrayList<>();
        if (spec.instructions() != null && !spec.instructions().isBlank()) {
            steps.add(new GuideStep.Instructions(spec.instructions()));
        }
        steps.add(new GuideStep.Instructions("Create an Atlassian API token. A token with scopes needs at least "
                + userScope + " so Credroster can tell whose it is. Atlassian cannot report a token's scopes, so you "
                + "confirm it matches this spec."));
        steps.add(new GuideStep.DeepLink("Open Atlassian's API tokens page",
                "https://id.atlassian.com/manage-profile/security/api-tokens"));
        steps.add(new GuideStep.Instructions("Paste it below as your Atlassian account email, a colon, and the token: "
                + "you@example.com:ATATT..."));
        return steps;
    }

    @Override
    public Inspection inspect(SecretValue value, SourceSettings settings) {
        Optional<String> site = site(settings);
        Optional<String> product = product(settings);
        if (site.isEmpty() || product.isEmpty()) {
            return Inspection.unknown("the Atlassian site or product setting is not valid");
        }
        String secret = value.reveal();
        int colon = secret.indexOf(':');
        if (colon < 1 || !secret.substring(0, colon).contains("@") || colon == secret.length() - 1) {
            return Inspection.dead("the value must be the account email and the token, as email:token");
        }
        Map<String, String> auth = Map.of("Authorization",
                "Basic " + Base64.getEncoder().encodeToString(secret.getBytes(StandardCharsets.UTF_8)),
                "Accept", "application/json");
        String path = product.get().equals("confluence") ? "/wiki/rest/api/user/current" : "/rest/api/3/myself";

        Optional<SourceHttp.Result> atSite = http.get(site.get() + path, auth);
        if (atSite.isEmpty()) {
            return Inspection.unknown("Atlassian could not be reached");
        }
        if (atSite.get().status() == 200) {
            return account(atSite.get().body());
        }
        if (atSite.get().status() != 401 && atSite.get().status() != 403) {
            return Inspection.unknown("Atlassian answered " + atSite.get().status());
        }
        // Refused at the site: a classic token that is wrong, or a scoped token, which only works at the gateway.
        Optional<String> cloudId = cloudId(site.get());
        if (cloudId.isEmpty()) {
            return Inspection.unknown("the site refused the token and its cloud id could not be read");
        }
        Optional<SourceHttp.Result> atGateway = http.get(GATEWAY + product.get() + "/" + cloudId.get() + path, auth);
        if (atGateway.isEmpty()) {
            return Inspection.unknown("Atlassian could not be reached");
        }
        SourceHttp.Result r = atGateway.get();
        if (r.status() == 200) {
            return account(r.body());
        }
        if (r.status() == 401) {
            return Inspection.dead("Atlassian rejected the token (401)");
        }
        if (r.status() == 403) {
            return Inspection.unknown("Atlassian would not say whose the token is (403): a token with scopes needs "
                    + (product.get().equals("confluence") ? "read:confluence-user" : "read:jira-user"));
        }
        return Inspection.unknown("Atlassian answered " + r.status());
    }

    private Inspection account(String body) {
        Optional<Map<String, Object>> user = object(body);
        if (user.isEmpty()) {
            return Inspection.unknown("Atlassian's answer could not be read");
        }
        Map<String, Object> u = user.get();
        // Confluence answers an unauthenticated request with an anonymous user rather than a 401.
        if ("anonymous".equals(u.get("type")) || Boolean.FALSE.equals(u.get("active"))) {
            return Inspection.dead("Atlassian reports the account as anonymous or inactive");
        }
        Optional<String> accountId = text(u.get("accountId"));
        if (accountId.isEmpty()) {
            return Inspection.unknown("Atlassian's answer has no account id");
        }
        Optional<String> name = text(u.get("emailAddress")).or(() -> text(u.get("email")))
                .or(() -> text(u.get("displayName")));
        return Inspection.live(Optional.empty(), Optional.empty(), accountId).withAccountName(name);
    }

    private Optional<String> cloudId(String site) {
        Optional<SourceHttp.Result> result = http.get(site + "/_edge/tenant_info", Map.of("Accept",
                "application/json"));
        if (result.isEmpty() || result.get().status() != 200) {
            return Optional.empty();
        }
        return object(result.get().body()).flatMap(t -> text(t.get("cloudId"))).filter(id -> id.matches(UUID));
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

    private static Optional<String> text(Object value) {
        return value == null || value.toString().isBlank() ? Optional.empty() : Optional.of(value.toString());
    }

    /** The site's origin, {@code https://<site>.atlassian.net}; any path given is dropped. */
    static Optional<String> site(SourceSettings settings) {
        if (settings.baseUrl() == null || settings.baseUrl().isBlank()) {
            return Optional.empty();
        }
        try {
            URI uri = URI.create(settings.baseUrl().trim());
            if (uri.getScheme() == null || uri.getHost() == null) {
                return Optional.empty();
            }
            return Optional.of(uri.getScheme() + "://" + uri.getHost() + (uri.getPort() > 0 ? ":" + uri.getPort()
                    : ""));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    private static Optional<String> product(SourceSettings settings) {
        String product = settings.value("product", "jira").trim().toLowerCase(Locale.ROOT);
        return product.equals("jira") || product.equals("confluence") ? Optional.of(product) : Optional.empty();
    }
}
