# Configuration reference

Every setting Credroster reads, in one place. How to use them for a deployment is in [deployment](setup/deployment.md).

Credroster reads its configuration from environment variables. Any property can be set through the environment by
upper-casing it and replacing `.` and `-` with `_`: `credroster.validation.interval` is `CREDROSTER_VALIDATION_INTERVAL`.
Where a property has a shorter variable of its own, the table names that one. Durations are ISO-8601 (`PT6H` is six
hours, `P1D` one day).

Never set `MICRONAUT_ENVIRONMENTS=dev` outside local development: the `dev` profile opens the management endpoints
anonymously, allows private-network outbound calls and enables the control panel.

## Required

| Variable | Meaning |
|---|---|
| `DATASOURCES_DEFAULT_URL`, `DATASOURCES_DEFAULT_USERNAME`, `DATASOURCES_DEFAULT_PASSWORD` | Postgres. Keep `?currentSchema=credroster` on the URL. |
| `CREDROSTER_SECRET_STORE_PLATFORM_TYPE` and its `CREDROSTER_SECRET_STORE_*` fields | Credroster's own (platform) secret store: `bao`, `vault`, `aws`, `azure` or `gcp`. No default. Every field is in [secret stores](setup/secret-stores.md#credrosters-own-platform-secret-store). |
| `OAUTH_ISSUER` | The OIDC issuer URL, whatever the provider. |
| `OAUTH_CLIENT_ID`, `OAUTH_CLIENT_SECRET` | The OIDC client. No default. The longer `MICRONAUT_SECURITY_OAUTH2_CLIENTS_OIDC_*` names also work and win when both are set. |
| `CREDROSTER_SOURCE_URL` (`credroster.source-url`) | Where the **Source** link at the bottom of the app's navigation points. Default `https://github.com/credroster/credroster`. If you run a modified Credroster for other people, the AGPL-3.0 (section 13) asks you to offer them its source: point this at your modified code. |
| `CREDROSTER_PUBLIC_URL` (`credroster.public-url`) | The address people use, for example `https://credroster.example.com`. Marks the session cookie `Secure` behind a TLS proxy, and is the base of links in emails (without it, emails have no links). |

## Organization and admins

| Variable (property) | Default | Meaning |
|---|---|---|
| `CREDROSTER_ADMINS` (`credroster.default-org.admins`) | none | Bootstrap admins: comma-separated emails that are always admins. Read on every request, never stored. |
| `CREDROSTER_ADMIN_GROUPS` (`credroster.default-org.admin-groups`) | `credroster-admins` | Identity provider groups or roles whose members are admins, read from the token's `groups`, `roles` and `realm_access.roles`. Read on every request, in addition to the groups on People and workloads → Admins. |
| `CREDROSTER_ORG_NAME` (`credroster.default-org.name`) | `Credroster` | First start only: the organization's name. After that, Site settings → General owns it. |
| `CREDROSTER_ORG_DOMAIN` (`credroster.default-org.domain`) | none | First start only: people whose email is on this domain join by signing in. After that, Site settings → General owns it. |
| `CREDROSTER_OPEN_SIGNUP` (`credroster.default-org.open-signup`) | `false` | With no domain set, whether anyone the identity provider lets in joins by signing in. Off: without a domain, only people an admin added, SCIM provisioned, bootstrap admins and admin-group members get in. Leave it off with Google, Entra ID's `common` endpoint or any provider that lets anyone sign in. |
| `CREDROSTER_REQUIRE_VERIFIED_EMAIL` (`credroster.auth.require-verified-email`) | `true` | Refuse a token whose `email_verified` is not true. Turn off only for a provider that cannot send it and whose emails are verified (see [Keycloak](setup/keycloak.md)). |
| `CREDROSTER_SESSION_SECONDS` (`credroster.session.seconds`) | `28800` | How long a sign-in lasts at most, however active the person is (8 hours). |
| `CREDROSTER_SESSION_IDLE_SECONDS` (`credroster.session.idle-seconds`) | `3600` | How long a sign-in lasts without a request (1 hour). |

Sign-ins are kept on the server, in Postgres. Logging out, or deactivating a person, ends their sign-ins at once.
Group changes at the identity provider, including leaving an admin group, apply at the next sign-in.

## Background work

| Property | Default | Meaning |
|---|---|---|
| `credroster.validation.interval` | `PT6H` | How often active and degraded credentials are checked again. A spec change or **Check again** checks them at once; the next scheduled check then comes this long after. |
| `credroster.validation.pending-retry` | `PT15M` | How often a credential that could not be checked yet is tried again, after quick retries at 30 seconds, 1 and 2 minutes. |
| `credroster.notifications.sweep-interval` | `P1D` | How often expiring items are announced and notices resolved. |
| `credroster.access-reviews.remind-interval` | `PT6H` | How often Credroster looks for access review reminders to send. |
| `credroster.audit.forward-settle` | `PT30S` | Audit streams send entries older than this. |
| `credroster.audit.forward-interval` | `PT10S` | How often each audit stream checks for new entries. |
| `credroster.audit.forward-batch` | `500` | Entries per request to an audit stream. |
| `credroster.audit.forward-budget` | `PT30S` | How long one audit stream run keeps sending. |
| `credroster.audit.purge-interval` | `P1D` | How often entries past the retention are deleted. |
| `credroster.jobs.enabled` | `true` | Run background jobs on this instance. |
| `credroster.jobs.poll-interval` | `2s` | How often the job runner looks for work. |

## Outbound calls and stores

| Variable (property) | Default | Meaning |
|---|---|---|
| `CREDROSTER_ALLOWED_PRIVATE_HOSTS` (`credroster.sources.allowed-private-hosts`) | none | Host names or CIDRs, comma separated, that sources, issuers, secret stores, SMTP servers and audit streams may reach on private or local addresses, for example `gitlab.internal.example.com,10.20.0.0/16`. Plain `http`, unencrypted SMTP and unencrypted syslog are allowed to the listed host names. Link-local addresses and cloud metadata services are refused even when listed. See [which addresses Credroster calls](sources/README.md#which-addresses-sources-may-call). |
| `credroster.sources.allow-private-hosts` | `false` | Development and tests only: every private address, plain `http` and unencrypted SMTP and syslog. Link-local and metadata addresses stay refused. In production, list hosts in `CREDROSTER_ALLOWED_PRIVATE_HOSTS` instead. |
| `credroster.secret-stores.ambient-credentials` | `true` | Let per-organization stores sign in as the identity Credroster runs as (AWS default chain, Azure workload or managed identity, Google metadata). See [secret stores](setup/secret-stores.md#how-saving-works). |
| `CREDROSTER_SECRET_STORE_PLATFORM_VERIFY_ON_START` | `true` | Write, read and delete a probe value in the platform store at startup, and refuse to start if that fails. |
| `CREDROSTER_SECRET_STORE_MEMORY_ENABLED` (`credroster.secret-store.memory.enabled`) | `false` | Allow the in-memory store. Development and tests only: values are lost on restart. |

## APIs

| Variable (property) | Default | Meaning |
|---|---|---|
| `CREDROSTER_ADMIN_API_RATE_LIMIT_PER_MINUTE` (`credroster.admin-api.rate-limit-per-minute`) | `300` | Requests per admin API key per minute before `429`; 0 turns it off. Per instance. |
| `CREDROSTER_CLI_SESSION_LIFETIME` (`credroster.cli.session-lifetime`) | `12h` | How long a CLI session from `credroster login` in the browser lasts; never longer than the organization's exchange token maximum. See [the CLI](tasks/cli.md#sign-in-with-your-browser). |

## Logs

| Variable | Default | Meaning |
|---|---|---|
| `CREDROSTER_LOG_FORMAT` | `text` | `text`, `json` (one object per line) or `color`. See [logs](setup/deployment.md#logs). |

## Local development only

`mise` loads `.env.local` (see `.env.example`), which `mise run keycloak-setup` writes, including the `OAUTH_*`
variables above. See
[development](../develop/development.md).
