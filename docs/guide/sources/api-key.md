# API key sources

For any HTTP service that authenticates requests with a key: OpenAI, Datadog, Cloudflare, an internal API.

Credroster checks a key by calling a **probe URL** with it. A success means the key works. Credroster cannot tell what a
key is allowed to do, so these credentials are always **attested**, never verified.

An organization can have as many API key sources as it needs, one per service, each with its own probe. Specs
choose one like any other source.

## Add a source

**Secrets → Sources → Add API key source**:

1. **Start from** a preset (see the list below), or leave it empty to set it up yourself.
2. **Key**: a short id, lowercase letters, digits and dashes, for example `openai` or `datadog-eu`. The source's id
   is `apikey:<key>`; it cannot change.
3. **Name**: shown in Credroster. A preset fills it in.

The source's settings open straight after, to check or adjust them. A preset only fills in the settings once: the
source is yours to edit, and later changes to presets in Credroster never change it.

A source can be deleted while no spec uses it.

The older single **Generic API key** source (id `apikey`) still works the same way, for specs that already use it.

## Settings

**Configure** shows the settings as `key=value` lines:

| Setting | Required | Default | Meaning |
|---|---|---|---|
| `name` | | the key | The name shown in Credroster. |
| `probeUrl` | yes | | The URL Credroster sends `GET` to with the key. Pick an endpoint that needs authentication, is cheap, has no side effects, and any valid key may call. |
| `authHeader` | no | `Authorization` | The header that carries the key. |
| `authScheme` | no | `Bearer` | The word before the key. Empty (`authScheme=`) or `none` sends the key on its own. `Basic` sends it as HTTP Basic auth: paste the value as `user:secret`. A scheme ending in `=` (such as `Token token=`) is joined to the key without a space. |
| `header.<Name>` | no | | A fixed extra header, for example `header.anthropic-version=2023-06-01`. One line per header. |
| `deadStatuses` | no | `401,403` | Comma-separated statuses that mean "this key is refused". |
| `revokeUrl` | no | | A URL where a key revokes itself. When set, revoking or replacing a credential calls it with the key, using the same headers as the probe; any 2xx counts as revoked. |
| `revokeMethod` | no | `DELETE` | The HTTP method for `revokeUrl`. |

The probe URL must be public `https` (see
[which addresses sources may call](README.md#which-addresses-sources-may-call)). Specs for a source cannot be
created until its `probeUrl` is set. For a secret with no URL to check it against, use a
[static secret](static.md) instead.

### Examples

Bearer token (the default):

```
probeUrl=https://api.example.com/v1/me
```

The key on its own in a custom header, plus a fixed version header:

```
probeUrl=https://api.anthropic.com/v1/models
authHeader=x-api-key
authScheme=none
header.anthropic-version=2023-06-01
```

HTTP Basic auth, with values pasted as `ACCOUNT_SID:AUTH_TOKEN`:

```
probeUrl=https://api.twilio.com/2010-04-01/Accounts.json
authScheme=Basic
```

## Presets

Each preset's probe was checked to refuse a made-up key with one of its `deadStatuses`.

| Preset | Probe | Key goes in |
|---|---|---|
| OpenAI | `https://api.openai.com/v1/models` | `Authorization: Bearer` |
| Anthropic | `https://api.anthropic.com/v1/models` | `x-api-key`, plus `anthropic-version` |
| Mistral | `https://api.mistral.ai/v1/models` | `Authorization: Bearer` |
| Groq | `https://api.groq.com/openai/v1/models` | `Authorization: Bearer` |
| Google Gemini | `https://generativelanguage.googleapis.com/v1beta/models` | `x-goog-api-key` (refused with 400) |
| Hugging Face | `https://huggingface.co/api/whoami-v2` | `Authorization: Bearer` |
| Cloudflare | `https://api.cloudflare.com/client/v4/user/tokens/verify` | `Authorization: Bearer` (API tokens; refused with 400). The [Cloudflare source](cloudflare.md) also checks permissions |
| DigitalOcean | `https://api.digitalocean.com/v2/account` | `Authorization: Bearer` |
| Vercel | `https://api.vercel.com/v2/user` | `Authorization: Bearer` |
| Netlify | `https://api.netlify.com/api/v1/user` | `Authorization: Bearer` |
| npm | `https://registry.npmjs.org/-/whoami` | `Authorization: Bearer` |
| GitLab | `https://gitlab.com/api/v4/user` | `PRIVATE-TOKEN` (change the host for self-managed GitLab) |
| HCP Terraform | `https://app.terraform.io/api/v2/account/details` | `Authorization: Bearer` |
| Buildkite | `https://api.buildkite.com/v2/access-token` | `Authorization: Bearer` |
| SendGrid | `https://api.sendgrid.com/v3/scopes` | `Authorization: Bearer` |
| Airtable | `https://api.airtable.com/v0/meta/whoami` | `Authorization: Bearer` |
| Datadog | `https://api.datadoghq.com/api/v1/validate` | `DD-API-KEY` (change the host for other Datadog sites) |
| Honeycomb | `https://api.honeycomb.io/1/auth` | `X-Honeycomb-Team` |
| CircleCI | `https://circleci.com/api/v2/me` | `Circle-Token` |
| Postman | `https://api.getpostman.com/me` | `X-Api-Key` |
| Figma | `https://api.figma.com/v1/me` | `X-Figma-Token` |
| PagerDuty | `https://api.pagerduty.com/abilities` | `Authorization: Token token=` |
| Notion | `https://api.notion.com/v1/users/me` | `Authorization: Bearer`, plus `Notion-Version` |
| Heroku | `https://api.heroku.com/account` | `Authorization: Bearer`, plus a versioned `Accept` |
| Twilio | `https://api.twilio.com/2010-04-01/Accounts.json` | Basic auth, value `ACCOUNT_SID:AUTH_TOKEN` |

Not included: Stripe (restricted keys can be refused by every cheap endpoint even when they work) and Slack (it
answers 200 even for a bad token).

## Define a spec

**Secrets → Specs → Add spec**, source: your API key source.

- **Scopes** and **Accept credentials the source cannot verify** are not shown: an API key cannot say what it may
  do, so the spec has no scopes and always accepts attested credentials.
- **Instructions for engineers**: what to create and where. This is the whole guide people see, so be specific (which
  console, which role, which name to give the key).

## How to make validation succeed

1. The source's `probeUrl` is set, and Credroster can reach it.
2. Calling the probe URL with the key, using the configured headers, returns a **2xx** status.

You can try the same request yourself:

```
curl -i -H "Authorization: Bearer $KEY" https://api.example.com/v1/me
```

| Probe answer | Result |
|---|---|
| 2xx | The key works: **Active**, attested. |
| One of `deadStatuses` (401 or 403 by default) | The key is refused: **Rejected** on first check, **Revoked** later. |
| Anything else (404, 429, 5xx), or no answer | Unknown: Credroster retries and the credential stays as it is. A 404 usually means a wrong `probeUrl`. |

## Troubleshooting

| Shown on the credential | Cause and fix |
|---|---|
| `the source rejected the credential` | The probe returned a refused status. Check the key, and that `authHeader`, `authScheme` and any `header.*` lines match what the service expects. |
| Stays **Pending**, `not checked yet: ...` | The probe returns something other than 2xx or a refused status, or cannot be reached. Check the URL with `curl`. It is tried again every 15 minutes. |
| `configure a probeUrl for the apikey source before adding specs` (when adding a spec) | Set `probeUrl` on the source first. |
