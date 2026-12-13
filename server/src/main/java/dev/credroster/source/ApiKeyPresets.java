package dev.credroster.source;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Ready-made settings for well-known APIs, offered when an admin adds an API key source. A preset only fills in the
 * settings once: the source created from it is the organization's own and can be edited freely, and changing a
 * preset here never changes existing sources.
 *
 * <p>Every probe URL was checked to answer a made-up key with the statuses listed in {@code deadStatuses}, so a wrong
 * key is rejected and a working one is accepted. Probes need to be callable by any valid key; services whose keys can
 * be restricted so far that a cheap endpoint is refused (Stripe) or that answer 200 for bad keys (Slack) are left out.
 */
public final class ApiKeyPresets {

    /**
     * @param id       stable preset id, also the suggested source key
     * @param name     display name
     * @param settings source settings, as an admin would write them
     * @param note     what to know when creating keys for it, shown next to the preset
     */
    public record Preset(String id, String name, Map<String, String> settings, String note) {
    }

    private static final List<Preset> PRESETS = List.of(
            bearer("openai", "OpenAI", "https://api.openai.com/v1/models", "An API key from platform.openai.com."),
            preset("anthropic", "Anthropic", "https://api.anthropic.com/v1/models",
                    "An API key from console.anthropic.com.",
                    "authHeader", "x-api-key", "authScheme", "none", "header.anthropic-version", "2023-06-01"),
            bearer("mistral", "Mistral", "https://api.mistral.ai/v1/models", "An API key from console.mistral.ai."),
            bearer("groq", "Groq", "https://api.groq.com/openai/v1/models", "An API key from console.groq.com."),
            preset("gemini", "Google Gemini", "https://generativelanguage.googleapis.com/v1beta/models",
                    "An API key from Google AI Studio.",
                    "authHeader", "x-goog-api-key", "authScheme", "none", "deadStatuses", "400,401,403"),
            bearer("huggingface", "Hugging Face", "https://huggingface.co/api/whoami-v2",
                    "An access token from huggingface.co/settings/tokens."),
            preset("cloudflare", "Cloudflare", "https://api.cloudflare.com/client/v4/user/tokens/verify",
                    "An API token (not the global API key) from dash.cloudflare.com/profile/api-tokens.",
                    "deadStatuses", "400,401,403"),
            bearer("digitalocean", "DigitalOcean", "https://api.digitalocean.com/v2/account",
                    "A personal access token from cloud.digitalocean.com/account/api/tokens."),
            bearer("vercel", "Vercel", "https://api.vercel.com/v2/user", "A token from vercel.com/account/tokens."),
            bearer("netlify", "Netlify", "https://api.netlify.com/api/v1/user",
                    "A personal access token from app.netlify.com/user/applications."),
            bearer("npm", "npm", "https://registry.npmjs.org/-/whoami", "An access token from npmjs.com."),
            preset("gitlab", "GitLab", "https://gitlab.com/api/v4/user",
                    "A personal access token. For self-managed GitLab, change the host in probeUrl.",
                    "authHeader", "PRIVATE-TOKEN", "authScheme", "none"),
            bearer("terraform", "HCP Terraform", "https://app.terraform.io/api/v2/account/details",
                    "A user API token from app.terraform.io/app/settings/tokens."),
            bearer("buildkite", "Buildkite", "https://api.buildkite.com/v2/access-token",
                    "An API access token from buildkite.com/user/api-access-tokens."),
            bearer("sendgrid", "SendGrid", "https://api.sendgrid.com/v3/scopes", "An API key from app.sendgrid.com."),
            bearer("airtable", "Airtable", "https://api.airtable.com/v0/meta/whoami",
                    "A personal access token from airtable.com/create/tokens."),
            preset("datadog", "Datadog", "https://api.datadoghq.com/api/v1/validate",
                    "An API key. For another Datadog site, change the host in probeUrl (for example api.datadoghq.eu).",
                    "authHeader", "DD-API-KEY", "authScheme", "none"),
            preset("honeycomb", "Honeycomb", "https://api.honeycomb.io/1/auth",
                    "An API key. For the EU region, use api.eu1.honeycomb.io in probeUrl.",
                    "authHeader", "X-Honeycomb-Team", "authScheme", "none"),
            preset("circleci", "CircleCI", "https://circleci.com/api/v2/me",
                    "A personal API token from app.circleci.com/settings/user/tokens.",
                    "authHeader", "Circle-Token", "authScheme", "none"),
            preset("postman", "Postman", "https://api.getpostman.com/me", "An API key from Postman's settings.",
                    "authHeader", "X-Api-Key", "authScheme", "none"),
            preset("figma", "Figma", "https://api.figma.com/v1/me",
                    "A personal access token from Figma's account settings.",
                    "authHeader", "X-Figma-Token", "authScheme", "none"),
            preset("pagerduty", "PagerDuty", "https://api.pagerduty.com/abilities", "A REST API key.",
                    "authScheme", "Token token="),
            preset("notion", "Notion", "https://api.notion.com/v1/users/me",
                    "An internal integration secret from notion.so/my-integrations.",
                    "header.Notion-Version", "2022-06-28"),
            preset("heroku", "Heroku", "https://api.heroku.com/account", "An API key or authorization token.",
                    "header.Accept", "application/vnd.heroku+json; version=3"),
            preset("twilio", "Twilio", "https://api.twilio.com/2010-04-01/Accounts.json",
                    "Paste the value as ACCOUNT_SID:AUTH_TOKEN (or API_KEY_SID:API_KEY_SECRET).",
                    "authScheme", "Basic"));

    private ApiKeyPresets() {
    }

    public static List<Preset> all() {
        return PRESETS;
    }

    public static Optional<Preset> find(String id) {
        return PRESETS.stream().filter(p -> p.id().equals(id)).findFirst();
    }

    private static Preset bearer(String id, String name, String probeUrl, String note) {
        return preset(id, name, probeUrl, note);
    }

    private static Preset preset(String id, String name, String probeUrl, String note, String... more) {
        Map<String, String> settings = new LinkedHashMap<>();
        settings.put("probeUrl", probeUrl);
        for (int i = 0; i + 1 < more.length; i += 2) {
            settings.put(more[i], more[i + 1]);
        }
        return new Preset(id, name, java.util.Collections.unmodifiableMap(settings), note);
    }
}
